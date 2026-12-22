package com.flashforge.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;

import com.flashforge.outbox.application.ClaimedOutboxEvent;
import com.flashforge.outbox.application.OutboxDispatcher;
import com.flashforge.outbox.application.OutboxLeaseLostException;
import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.payment.application.PaymentInitiationHandler;
import com.flashforge.paymentsimulator.ChaosPaymentGateway.Fault;
import com.flashforge.support.InvariantAssertions.StockSnapshot;
import com.flashforge.support.WorkerThread;

/**
 * PAY-002 under lease races and crashes, against a real PostgreSQL ({@code TestingStrategy.md} §3.5, §3.4.3):
 * the lease token on the D0 renewal (O-16), an old owner's late outcome (O-15), a crash between {@code authorize}
 * and the outcome transaction followed by redelivery (P-02), and an attempt that T6' made {@code UNKNOWN} while
 * the handler waited for its answer (P-06). No {@code Thread.sleep}: a test hook in the gateway stops the handler
 * at the exact point, leases are expired relative to the database clock, and latches order the threads.
 */
class PaymentLeaseIT extends PaymentTestSupport {

    /**
     * O-15: A has dispatched and got {@code SUCCEEDED} but is held before its outcome transaction; its lease expires;
     * B claims the event, dispatches again (same ID) and commits T4 + {@code PROCESSED}. When A goes on, its attempt
     * gate changes nothing and its {@code PROCESSED} write changes no row: A's transaction rolls back, the lease loss
     * is counted. One {@code PaymentSucceeded}, stock sold once, one simulator row with two requests.
     */
    @Test
    void o15AnOldOwnersLateOutcomeIsDiscarded() {
        PendingOrder order = pendingOrder(2);
        CountDownLatch answered = new CountDownLatch(1);
        CountDownLatch goOn = new CountDownLatch(1);
        HookedGateway gatewayOfA = new HookedGateway(gateway).afterAuthorize(() -> {
            answered.countDown();
            await(goOn);
        });
        OutboxDispatcher dispatcherOfA = dispatcherWith(handlerWith(gatewayOfA));
        double leaseLostBefore = leaseLostCount();

        Future<Integer> roundOfA = WorkerThread.submit(workerTaskScheduler, dispatcherOfA::runOnce);
        await(answered);
        OffsetDateTime firstDispatch = authorizationStartedAt(order.attemptId());
        expireLease(order.eventId());
        runRound(applicationDispatcher);

        assertThat(attempt(order.attemptId())).containsEntry("status", "SUCCEEDED")
                .containsEntry("authorize_request_count", 2);
        assertThat(event(order.eventId())).containsEntry("status", "PROCESSED").containsEntry("attempt_count", 2);

        goOn.countDown();
        WorkerThread.await(roundOfA, 60);

        assertThat(leaseLostCount()).isEqualTo(leaseLostBefore + 1);
        assertThat(attempt(order.attemptId())).containsEntry("status", "SUCCEEDED")
                .containsEntry("authorize_request_count", 2);
        assertThat(authorizationStartedAt(order.attemptId())).isEqualTo(firstDispatch);
        assertThat(paymentEvents(order.attemptId(), OutboxEventType.PAYMENT_SUCCEEDED)).isEqualTo(1);
        assertThat(event(order.eventId())).containsEntry("status", "PROCESSED").containsEntry("attempt_count", 2);
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(8, 0));
        assertThat(simulatedPayments()).isEqualTo(1);
        assertThat(simulatedPayment(order.attemptId())).containsEntry("status", "SUCCEEDED")
                .containsEntry("authorize_calls", 2);
        assertThat(gatewayOfA.authorizeCalls()).isEqualTo(1);
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * O-16 (a): A claims, its lease expires, B claims; A's D0 then fails on the token: the whole D0 rolls back
     * (no dispatch recorded by A) and A sends no {@code authorize}. B still owns the event.
     */
    @Test
    void o16aARenewalWithALostTokenRollsD0BackAndSendsNothing() {
        PendingOrder order = pendingOrder(1);
        ClaimedOutboxEvent claimOfA = claimOrderCreated();
        expireLease(order.eventId());
        ClaimedOutboxEvent claimOfB = claimOrderCreated();
        HookedGateway gatewayOfA = new HookedGateway(gateway);
        PaymentInitiationHandler handlerOfA = handlerWith(gatewayOfA);

        assertThatThrownBy(() -> WorkerThread.call(workerTaskScheduler, () -> {
            handlerOfA.handle(claimOfA);
            return null;
        })).isInstanceOf(OutboxLeaseLostException.class);

        assertThat(gatewayOfA.authorizeCalls()).isZero();
        assertThat(attempt(order.attemptId())).containsEntry("status", "PENDING")
                .containsEntry("authorization_started_at", null).containsEntry("authorize_request_count", 0);
        assertThat(jdbcClient.sql("SELECT locked_by FROM outbox_events WHERE id = :id")
                .param("id", order.eventId()).query(String.class).single()).isEqualTo(claimOfB.leaseToken());
        assertThat(simulatedPayments()).isZero();
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * O-16 (b): A's lease expires and nobody claims; A's D0 fails all the same (an expired lease is never revived):
     * nothing recorded, nothing sent. The event is open for the next claim, which pays the order.
     */
    @Test
    void o16bARenewalOfAnExpiredLeaseRollsD0BackAndTheNextClaimPays() {
        PendingOrder order = pendingOrder(1);
        ClaimedOutboxEvent claimOfA = claimOrderCreated();
        expireLease(order.eventId());
        HookedGateway gatewayOfA = new HookedGateway(gateway);
        PaymentInitiationHandler handlerOfA = handlerWith(gatewayOfA);

        assertThatThrownBy(() -> WorkerThread.call(workerTaskScheduler, () -> {
            handlerOfA.handle(claimOfA);
            return null;
        })).isInstanceOf(OutboxLeaseLostException.class);

        assertThat(gatewayOfA.authorizeCalls()).isZero();
        assertThat(attempt(order.attemptId())).containsEntry("authorization_started_at", null)
                .containsEntry("authorize_request_count", 0);
        assertThat(simulatedPayments()).isZero();

        runRound(applicationDispatcher);

        assertThat(attempt(order.attemptId())).containsEntry("status", "SUCCEEDED")
                .containsEntry("authorize_request_count", 1);
        assertThat(event(order.eventId())).containsEntry("status", "PROCESSED").containsEntry("attempt_count", 2);
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * P-02 (P-10 (a)): the worker dies after {@code authorize} answered {@code SUCCEEDED}, before the outcome
     * transaction. Nothing is recorded on the event; after its lease expires the event is claimed again, D0 runs
     * again ({@code authorization_started_at} unchanged, count 2), the same ID gets the recorded decision, and T4 is
     * applied once. The simulator has one row with two requests.
     */
    @Test
    void p02ACrashAfterAuthorizeIsRecoveredByRedeliveryWithoutASecondPayment() {
        PendingOrder order = pendingOrder(2);
        ClaimedOutboxEvent claim = claimOrderCreated();
        HookedGateway crashingGateway = new HookedGateway(gateway).afterAuthorize(() -> {
            throw new SimulatedCrash();
        });
        PaymentInitiationHandler crashingHandler = handlerWith(crashingGateway);

        assertThatThrownBy(() -> WorkerThread.call(workerTaskScheduler, () -> {
            crashingHandler.handle(claim);
            return null;
        })).isInstanceOf(SimulatedCrash.class);

        OffsetDateTime firstDispatch = authorizationStartedAt(order.attemptId());
        assertThat(firstDispatch).isNotNull();
        assertThat(attempt(order.attemptId())).containsEntry("status", "PENDING")
                .containsEntry("authorize_request_count", 1);
        assertThat(eventStatus(order.eventId())).isEqualTo("PROCESSING");
        assertThat(simulatedPayment(order.attemptId())).containsEntry("status", "SUCCEEDED")
                .containsEntry("authorize_calls", 1);
        invariantAssertions.assertAllStateInvariants();

        expireLease(order.eventId());
        runRound(applicationDispatcher);

        assertThat(attempt(order.attemptId())).containsEntry("status", "SUCCEEDED")
                .containsEntry("authorize_request_count", 2);
        assertThat(authorizationStartedAt(order.attemptId())).isEqualTo(firstDispatch);
        assertThat(paymentEvents(order.attemptId(), OutboxEventType.PAYMENT_SUCCEEDED)).isEqualTo(1);
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(8, 0));
        assertThat(simulatedPayments()).isEqualTo(1);
        assertThat(simulatedPayment(order.attemptId())).containsEntry("authorize_calls", 2);
        assertThat(event(order.eventId())).containsEntry("status", "PROCESSED").containsEntry("attempt_count", 2);
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * P-06: while the handler waits for its (lost) response, T6' makes the attempt {@code UNKNOWN} (emulated: the
     * stale PENDING worker is PAY-004; the fixture writes what T6' writes, including its
     * {@code PaymentOutcomeUnknown} {@code STALE_PENDING}). The handler's T6 gate changes nothing: the event is
     * {@code PROCESSED}, there is no second {@code PaymentOutcomeUnknown}, the attempt keeps T6''s schedule.
     */
    @Test
    void p06ATimeoutOnAnAttemptThatIsAlreadyUnknownChangesNothing() {
        PendingOrder order = pendingOrder(1);
        chaos.inject(Fault.DROP_RESPONSE);
        HookedGateway gatewayWithT6Prime = new HookedGateway(gateway).afterAuthorize(() -> emulateT6Prime(order));
        OutboxDispatcher dispatcher = dispatcherWith(handlerWith(gatewayWithT6Prime));

        runRound(dispatcher);

        Map<String, Object> attempt = attempt(order.attemptId());
        assertThat(attempt).containsEntry("status", "UNKNOWN").containsEntry("authorize_request_count", 1);
        assertThat(((Number) attempt.get("first_check_seconds")).doubleValue()).isLessThan(1.0);
        assertThat(event(order.eventId())).containsEntry("status", "PROCESSED").containsEntry("attempt_count", 1);
        assertThat(paymentEvents(order.attemptId(), OutboxEventType.PAYMENT_OUTCOME_UNKNOWN)).isEqualTo(1);
        assertThat(jdbcClient.sql("""
                        SELECT payload ->> 'reason' FROM outbox_events
                         WHERE aggregate_id = :id AND event_type = 'PaymentOutcomeUnknown'
                        """).param("id", order.attemptId()).query(String.class).single()).isEqualTo("STALE_PENDING");
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(10, 1));
        invariantAssertions.assertAllStateInvariants();
    }

    /** What T6' (PAY-004, §6.5.2) writes for the attempt, in its own transaction. */
    private void emulateT6Prime(PendingOrder order) {
        jdbcClient.sql("""
                        WITH unknown AS (
                            UPDATE payment_attempts
                               SET status = 'UNKNOWN', reconcile_deadline_at = clock_timestamp() + interval '15 minutes',
                                   next_reconcile_at = clock_timestamp(), updated_at = clock_timestamp()
                             WHERE id = :id AND status = 'PENDING' AND authorization_started_at IS NOT NULL
                            RETURNING id, order_id, reconcile_deadline_at)
                        INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, schema_version, payload,
                                                   status, next_attempt_at)
                        SELECT gen_random_uuid(), 'PAYMENT', id, 'PaymentOutcomeUnknown', 1,
                               jsonb_build_object('orderId', order_id::text, 'paymentAttemptId', id::text,
                                                  'reason', 'STALE_PENDING', 'reconcileDeadlineAt',
                                                  reconcile_deadline_at::text),
                               'PENDING', clock_timestamp()
                          FROM unknown
                        """).param("id", order.attemptId()).update();
    }
}
