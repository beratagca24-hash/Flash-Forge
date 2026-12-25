package com.flashforge.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.payment.application.ClaimedAttempt;
import com.flashforge.payment.application.PaymentGateway.Query;
import com.flashforge.payment.application.PaymentGateway.QueryStatus;
import com.flashforge.payment.application.PaymentReconciler;
import com.flashforge.payment.application.ReconciliationResult;
import com.flashforge.payment.domain.PaymentAttemptStatus;
import com.flashforge.paymentsimulator.PaymentSimulator.Scenario;
import com.flashforge.support.InvariantAssertions.StockSnapshot;
import com.flashforge.support.Repetitions;
import com.flashforge.support.WorkerThread;

/**
 * PAY-003 under lease races, against a real PostgreSQL ({@code TestingStrategy.md} §3.4.1, ADR-010): an old owner's
 * late R1 (R-10) and late outcome (R-15) are discarded by the token, a renewal with a lost or expired lease makes no
 * call (R-16), an expired lease is taken over with a new token that invalidates the old one everywhere (R-17), the
 * renewal before the repeated {@code authorize} is fenced too, and an outcome that cannot be recorded falls back to
 * R1. No {@code Thread.sleep}: a spy gateway stops a reconciler at the exact point, leases are expired relative to the
 * database clock, and latches order the threads.
 */
class ReconciliationLeaseIT extends ReconciliationTestSupport {

    /**
     * R-10: A queries ({@code PENDING}) and is held before its R1; its lease expires; B claims the attempt. A's R1
     * ({@code locked_by = A}) changes no row: nothing of A is written, the loss is counted, B keeps its lease.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void r10AnOldOwnersLateRescheduleChangesNothing() {
        PendingOrder order = unknownOrder(1, false);
        providerDecides(order, Scenario.HOLD);
        CountDownLatch answered = new CountDownLatch(1);
        CountDownLatch goOn = new CountDownLatch(1);
        PaymentReconciler reconcilerOfA = reconcilerWith(new SpyGateway(gateway).afterAnswer(() -> {
            answered.countDown();
            await(goOn);
        }));
        double lostBefore = reconciliationLeaseLostCount();

        Future<Integer> roundOfA = WorkerThread.submit(workerTaskScheduler, reconcilerOfA::runOnce);
        await(answered);
        expireAttemptLease(order.attemptId());
        ClaimedAttempt claimOfB = claimAttempt(applicationReconciler);
        goOn.countDown();
        WorkerThread.await(roundOfA, 60);

        assertThat(reconciliationLeaseLostCount()).isEqualTo(lostBefore + 1);
        assertThat(reconcileRow(order.attemptId())).containsEntry("status", "UNKNOWN")
                .containsEntry("reconcile_attempts", 0).containsEntry("last_reconcile_error", null)
                .containsEntry("locked_by", claimOfB.leaseToken());

        assertThat(reconcile(applicationReconciler, claimOfB)).isEqualTo(ReconciliationResult.STILL_UNKNOWN);
        assertThat(reconcileRow(order.attemptId())).containsEntry("reconcile_attempts", 1)
                .containsEntry("locked_by", null);
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * R-15: A got a (stale) {@code FAILED} answer and is held before its outcome transaction; its lease expires; B
     * claims, queries {@code SUCCEEDED} and commits T4. A's T5 gate ({@code locked_by = A}) changes no row and the
     * transaction writes nothing: the attempt stays {@code SUCCEEDED}, the order {@code CONFIRMED}, one
     * {@code PaymentSucceeded}, no {@code PaymentFailed}, the stock sold once; the loss is counted.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void r15AnOldOwnersLateOutcomeIsDiscarded() {
        PendingOrder order = unknownOrder(2, false);
        providerDecides(order, Scenario.SUCCEED);
        CountDownLatch answered = new CountDownLatch(1);
        CountDownLatch goOn = new CountDownLatch(1);
        PaymentReconciler reconcilerOfA = reconcilerWith(new SpyGateway(gateway)
                .answeringQueryWith(new Query(QueryStatus.FAILED, "CARD_DECLINED"))
                .afterAnswer(() -> {
                    answered.countDown();
                    await(goOn);
                }));
        double lostBefore = reconciliationLeaseLostCount();

        Future<Integer> roundOfA = WorkerThread.submit(workerTaskScheduler, reconcilerOfA::runOnce);
        await(answered);
        expireAttemptLease(order.attemptId());
        assertThat(runReconciliation(applicationReconciler)).isEqualTo(1);
        assertThat(attemptStatus(order.attemptId())).isEqualTo("SUCCEEDED");
        goOn.countDown();
        WorkerThread.await(roundOfA, 60);

        assertThat(reconciliationLeaseLostCount()).isEqualTo(lostBefore + 1);
        assertThat(attempt(order.attemptId())).containsEntry("status", "SUCCEEDED").containsEntry("failure_code", null)
                .containsEntry("locked_by", null);
        assertThat(orderStatus(order.orderId())).isEqualTo("CONFIRMED");
        assertThat(paymentEvents(order.attemptId(), OutboxEventType.PAYMENT_SUCCEEDED)).isEqualTo(1);
        assertThat(paymentEvents(order.attemptId(), OutboxEventType.PAYMENT_FAILED)).isZero();
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(8, 0));
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * R-16 (a): A claims; its lease expires; B claims; A's renewal before its call changes no row: A makes no call at
     * all, and B's token and {@code locked_until} are unchanged.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void r16aARenewalWithALostTokenMakesNoCall() {
        PendingOrder order = unknownOrder(1, false);
        SpyGateway gatewayOfA = new SpyGateway(gateway);
        PaymentReconciler reconcilerOfA = reconcilerWith(gatewayOfA);
        ClaimedAttempt claimOfA = claimAttempt(reconcilerOfA);
        expireAttemptLease(order.attemptId());
        ClaimedAttempt claimOfB = claimAttempt(applicationReconciler);
        Map<String, Object> leaseOfB = reconcileRow(order.attemptId());
        double lostBefore = reconciliationLeaseLostCount();

        assertThat(reconcile(reconcilerOfA, claimOfA)).isEqualTo(ReconciliationResult.LEASE_LOST);

        assertThat(gatewayOfA.calls()).isZero();
        assertThat(reconciliationLeaseLostCount()).isEqualTo(lostBefore + 1);
        Map<String, Object> after = reconcileRow(order.attemptId());
        assertThat(after.get("locked_by")).isEqualTo(claimOfB.leaseToken());
        assertThat(after.get("locked_until")).isEqualTo(leaseOfB.get("locked_until"));
        assertThat(after).containsEntry("authorize_request_count", 1).containsEntry("reconcile_attempts", 0);
    }

    /**
     * R-16 (b): A claims; its lease expires and nobody claims; A's renewal changes no row all the same (an expired
     * lease is never revived): no call. The attempt is open for the next claim, which reconciles it.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void r16bARenewalOfAnExpiredLeaseMakesNoCallAndTheNextClaimReconciles() {
        PendingOrder order = unknownOrder(1, false);
        providerDecides(order, Scenario.SUCCEED);
        SpyGateway gatewayOfA = new SpyGateway(gateway);
        PaymentReconciler reconcilerOfA = reconcilerWith(gatewayOfA);
        ClaimedAttempt claimOfA = claimAttempt(reconcilerOfA);
        expireAttemptLease(order.attemptId());

        assertThat(reconcile(reconcilerOfA, claimOfA)).isEqualTo(ReconciliationResult.LEASE_LOST);

        assertThat(gatewayOfA.calls()).isZero();
        assertThat(reconcileRow(order.attemptId())).containsEntry("status", "UNKNOWN")
                .containsEntry("locked_by", claimOfA.leaseToken());
        assertThat(runReconciliation(applicationReconciler)).isEqualTo(1);
        assertThat(attemptStatus(order.attemptId())).isEqualTo("SUCCEEDED");
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * R-17: A claims and stops; its {@code locked_until} is moved to one second ago. B's claim returns the same
     * attempt with a new token and new {@code locked_at} / {@code locked_until}; A's token is valid for no write any
     * more: renewal, R1 and every terminal transition change no row.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void r17AnExpiredLeaseIsTakenOverAndTheOldTokenIsDeadEverywhere() {
        PendingOrder order = unknownOrder(1, false);
        ClaimedAttempt claimOfA = claimAttempt(applicationReconciler);
        Map<String, Object> leaseOfA = reconcileRow(order.attemptId());
        expireAttemptLease(order.attemptId());

        ClaimedAttempt claimOfB = claimAttempt(applicationReconciler);

        assertThat(claimOfB.id()).isEqualTo(order.attemptId());
        assertThat(claimOfB.leaseToken()).isNotEqualTo(claimOfA.leaseToken());
        Map<String, Object> leaseOfB = reconcileRow(order.attemptId());
        assertThat(leaseOfB.get("locked_by")).isEqualTo(claimOfB.leaseToken());
        assertThat(instant(leaseOfB, "locked_at")).isAfter(instant(leaseOfA, "locked_at"));
        assertThat(instant(leaseOfB, "locked_until")).isAfter(instant(leaseOfA, "locked_until"));

        String tokenOfA = claimOfA.leaseToken();
        assertThat(attemptRepository.renewLease(order.attemptId(), tokenOfA, Duration.ofSeconds(30), false)).isZero();
        assertThat(attemptRepository.reschedule(order.attemptId(), tokenOfA, Duration.ofSeconds(30),
                Duration.ofMinutes(5), "late")).isEmpty();
        for (PaymentAttemptStatus target : new PaymentAttemptStatus[] {PaymentAttemptStatus.SUCCEEDED,
                PaymentAttemptStatus.FAILED, PaymentAttemptStatus.VOIDED}) {
            String code = target == PaymentAttemptStatus.FAILED ? "CARD_DECLINED" : null;
            Optional<?> changed = inTransaction(() -> attemptRepository.markTerminalLeased(order.attemptId(), target,
                    code, tokenOfA));
            assertThat(changed).as(target.name()).isEmpty();
        }
        assertThat(reconcileRow(order.attemptId())).containsEntry("status", "UNKNOWN")
                .containsEntry("locked_by", claimOfB.leaseToken()).containsEntry("reconcile_attempts", 0);
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * The renewal before the repeated {@code authorize} is fenced as well (ADR-010 §3: before every external call):
     * A's {@code query} answers {@code NOT_FOUND}; meanwhile its lease expires and B claims; A's second renewal
     * changes no row, so A sends no {@code authorize} and counts no request.
     */
    @Test
    void theRenewalBeforeTheRepeatedAuthorizeIsFencedToo() {
        PendingOrder order = unknownOrder(1, false);
        ClaimedAttempt[] claimOfB = new ClaimedAttempt[1];
        SpyGateway gatewayOfA = new SpyGateway(gateway);
        gatewayOfA.afterAnswer(() -> {
            if (gatewayOfA.queries() == 1 && claimOfB[0] == null) {
                expireAttemptLease(order.attemptId());
                claimOfB[0] = claimAttempt(applicationReconciler);
            }
        });
        PaymentReconciler reconcilerOfA = reconcilerWith(gatewayOfA);
        ClaimedAttempt claimOfA = claimAttempt(reconcilerOfA);

        assertThat(reconcile(reconcilerOfA, claimOfA)).isEqualTo(ReconciliationResult.LEASE_LOST);

        assertThat(gatewayOfA.queries()).isEqualTo(1);
        assertThat(gatewayOfA.authorizes()).isZero();
        assertThat(reconcileRow(order.attemptId())).containsEntry("authorize_request_count", 1)
                .containsEntry("locked_by", claimOfB[0].leaseToken());
        assertThat(simulatedPayments()).isZero();
    }

    /**
     * An answer that cannot be recorded (here rule 3 of §6.0: the order no longer follows its attempt) rolls the
     * outcome transaction back entirely and falls back to R1 with the reason: the attempt stays {@code UNKNOWN}, its
     * lease released, nothing else changed. Once the cause is gone, the next check applies the outcome.
     */
    @Test
    void anOutcomeThatCannotBeRecordedIsRolledBackAndRescheduled() {
        PendingOrder order = unknownOrder(2, false);
        providerDecides(order, Scenario.SUCCEED);
        jdbcClient.sql("UPDATE orders SET status = 'CONFIRMED' WHERE id = :id").param("id", order.orderId()).update();

        assertThat(runReconciliation(applicationReconciler)).isEqualTo(1);

        Map<String, Object> row = reconcileRow(order.attemptId());
        assertThat(row).containsEntry("status", "UNKNOWN").containsEntry("reconcile_attempts", 1)
                .containsEntry("locked_by", null);
        assertThat((String) row.get("last_reconcile_error"))
                .startsWith("recording SUCCEEDED failed: IllegalStateException");
        assertThat(paymentEvents(order.attemptId(), OutboxEventType.PAYMENT_SUCCEEDED)).isZero();
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(10, 2));

        jdbcClient.sql("UPDATE orders SET status = 'PENDING_PAYMENT' WHERE id = :id").param("id", order.orderId())
                .update();
        makeDue(order.attemptId());
        runReconciliation(applicationReconciler);
        assertThat(attemptStatus(order.attemptId())).isEqualTo("SUCCEEDED");
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(8, 0));
        invariantAssertions.assertAllStateInvariants();
    }

    private <T> T inTransaction(java.util.function.Supplier<T> work) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return template.execute(status -> work.get());
    }

    private static Instant instant(Map<String, Object> row, String column) {
        return ((Timestamp) row.get(column)).toInstant();
    }
}
