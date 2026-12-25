package com.flashforge.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.MDC;

import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.payment.application.PaymentGateway.Query;
import com.flashforge.payment.application.PaymentGateway.QueryStatus;
import com.flashforge.payment.application.PaymentReconciler;
import com.flashforge.paymentsimulator.ChaosPaymentGateway.Fault;
import com.flashforge.paymentsimulator.PaymentSimulator.Scenario;
import com.flashforge.shared.correlation.CorrelationId;
import com.flashforge.support.InvariantAssertions.StockSnapshot;
import com.flashforge.support.Repetitions;

/**
 * PAY-003 against a real PostgreSQL and the payment simulator ({@code TestingStrategy.md} §3.4.1, §3.4.3): the
 * reconciliation worker's mapping of every provider answer before the deadline (query, {@code NOT_FOUND} → the
 * same {@code authorize}) and after it (void), R1 with its schedule, the void retries without limit while the
 * provider is unreachable, and the reconciliation half of P-07 and P-11. Every outcome goes through the same
 * transitions as the handler's, so the order, reservation, stock and outcome events follow, and invariants 1–5 hold
 * after every path. Rounds run on a worker thread; times are relative to the database clock.
 */
class ReconciliationIT extends ReconciliationTestSupport {

    /** R-02 rows, each {@link Repetitions#CHAOS} times (TEST-009). */
    static Stream<Arguments> r02Answers() {
        return Repetitions.times(Repetitions.CHAOS,
                Arguments.of("SUCCEED", "SUCCEEDED", "CONFIRMED", "CONFIRMED", 8L, 0L),
                Arguments.of("FAIL", "FAILED", "PAYMENT_FAILED", "RELEASED", 10L, 0L),
                Arguments.of("VOID", "VOIDED", "PAYMENT_FAILED", "RELEASED", 10L, 0L));
    }

    /** R-05 – R-07 rows, each {@link Repetitions#CHAOS} times (TEST-009). */
    static Stream<Arguments> r05r06r07Answers() {
        return Repetitions.times(Repetitions.CHAOS,
                Arguments.of("HOLD", "VOIDED", "PAYMENT_FAILED", 10L, 0L, "VOIDED"),
                Arguments.of("NONE", "VOIDED", "PAYMENT_FAILED", 10L, 0L, "VOIDED"),
                Arguments.of("SUCCEED", "SUCCEEDED", "CONFIRMED", 8L, 0L, "SUCCEEDED"),
                Arguments.of("FAIL", "FAILED", "PAYMENT_FAILED", 10L, 0L, "FAILED"));
    }

    /** R-14 rows, each {@link Repetitions#CHAOS} times (TEST-009). */
    static Stream<Arguments> r14Scenarios() {
        return Repetitions.times(Repetitions.CHAOS,
                Arguments.of("SUCCEED", "SUCCEEDED", 8L, 0L),
                Arguments.of("FAIL", "FAILED", 10L, 0L),
                Arguments.of("HOLD", "UNKNOWN", 10L, 2L));
    }

    /**
     * R-01: a handler {@code authorize} that timed out (lost response) → T6: deadline = start + 15 min, first check
     * 24–36 s later; order, reservation and stock unchanged; the lease columns empty.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void r01ATimeoutInTheHandlerMakesTheAttemptUnknownWithItsSchedule() {
        PendingOrder order = pendingOrder(2);
        chaos.inject(Fault.DROP_RESPONSE);

        runRound(applicationDispatcher);

        Map<String, Object> attempt = attempt(order.attemptId());
        assertThat(attempt).containsEntry("status", "UNKNOWN").containsEntry("locked_by", null)
                .containsEntry("reconcile_attempts", 0);
        assertThat(((Number) attempt.get("deadline_seconds")).doubleValue()).isBetween(899.0, 901.0);
        assertThat(((Number) attempt.get("first_check_seconds")).doubleValue()).isBetween(23.9, 36.1);
        assertThat(orderStatus(order.orderId())).isEqualTo("PENDING_PAYMENT");
        assertThat(reservationStatus(order.reservationId())).isEqualTo("PAYMENT_PENDING");
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(10, 2));
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * R-02: before the deadline, {@code query} → {@code SUCCEEDED} / {@code FAILED} / {@code VOIDED} → T4 / T5 / T7,
     * the lease cleared in the same statement, the outcome event written once, the stock sold or released once; no
     * {@code authorize} and no {@code void}.
     */
    @ParameterizedTest(name = "[{index}] query {0} -> {1}")
    @MethodSource("r02Answers")
    void r02ADefiniteQueryAnswerIsApplied(String provider, String attemptStatus, String orderStatus,
            String reservationStatus, long onHand, long reserved) {
        PendingOrder order = unknownOrder(2, false);
        if (provider.equals("VOID")) {
            providerVoided(order);
        } else {
            providerDecides(order, Scenario.valueOf(provider));
        }
        SpyGateway spy = new SpyGateway(gateway);
        String outcome = attemptStatus.toLowerCase(Locale.ROOT);
        double observedBefore = reconciliationObservations("query", outcome);

        assertThat(runReconciliation(reconcilerWith(spy))).isEqualTo(1);

        // OPS-003, OPS-004: one observation (span and timer) per reconciled attempt, tagged with its result.
        assertThat(reconciliationObservations("query", outcome)).isEqualTo(observedBefore + 1);
        assertThat(spy.queries()).isEqualTo(1);
        assertThat(spy.authorizes()).isZero();
        assertThat(spy.voids()).isZero();
        assertThat(reconcileRow(order.attemptId())).containsEntry("status", attemptStatus)
                .containsEntry("locked_by", null).containsEntry("locked_at", null).containsEntry("locked_until", null)
                .containsEntry("authorize_request_count", 1);
        assertThat(orderStatus(order.orderId())).isEqualTo(orderStatus);
        assertThat(reservationStatus(order.reservationId())).isEqualTo(reservationStatus);
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(onHand, reserved));
        OutboxEventType outcomeEvent = switch (attemptStatus) {
            case "SUCCEEDED" -> OutboxEventType.PAYMENT_SUCCEEDED;
            case "FAILED" -> OutboxEventType.PAYMENT_FAILED;
            default -> OutboxEventType.PAYMENT_VOIDED;
        };
        assertThat(paymentEvents(order.attemptId(), outcomeEvent)).isEqualTo(1);
        invariantAssertions.assertAllStateInvariants();

        assertThat(runReconciliation(reconcilerWith(spy))).as("a terminal attempt is never claimed").isZero();
        assertThat(spy.calls()).isEqualTo(1);
    }

    /**
     * R-03: before the deadline, {@code query} → {@code PENDING} (the provider holds) → R1: {@code reconcile_attempts
     * + 1}, the next check {@code jitter(60 s)} later and not after the deadline, the reason in
     * {@code last_reconcile_error}, the lease released; the stock stays reserved. Not due again in the same round.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void r03AQueryAnsweredPendingIsRescheduled() {
        PendingOrder order = unknownOrder(1, false);
        providerDecides(order, Scenario.HOLD);
        double observedBefore = reconciliationObservations("query", "still_unknown");

        assertThat(runReconciliation(applicationReconciler)).isEqualTo(1);

        assertThat(reconciliationObservations("query", "still_unknown")).isEqualTo(observedBefore + 1);

        Map<String, Object> row = reconcileRow(order.attemptId());
        assertThat(row).containsEntry("status", "UNKNOWN").containsEntry("reconcile_attempts", 1)
                .containsEntry("locked_by", null).containsEntry("locked_at", null).containsEntry("locked_until", null)
                .containsEntry("before_deadline", true)
                .containsEntry("last_reconcile_error", "query answered PENDING");
        assertThat(((Number) row.get("next_check_seconds")).doubleValue()).isBetween(47.9, 72.1);
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(10, 1));
        assertThat(runReconciliation(applicationReconciler)).isZero();
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * R-04 (SQL half; the delay function is {@code ReconciliationScheduleTest}): a delay that would pass the
     * deadline is cut to it ({@code LEAST}), so the void is never late because of the jitter.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void r04ADelayBeyondTheDeadlineIsCutToTheDeadline() {
        PendingOrder order = unknownOrder(1, false);
        providerDecides(order, Scenario.HOLD);
        jdbcClient.sql("""
                        UPDATE payment_attempts SET reconcile_attempts = 4,
                               reconcile_deadline_at = clock_timestamp() + interval '2 minutes'
                         WHERE id = :id
                        """).param("id", order.attemptId()).update();

        runReconciliation(applicationReconciler);

        assertThat(reconcileRow(order.attemptId())).containsEntry("reconcile_attempts", 5)
                .containsEntry("at_deadline", true);
    }

    /**
     * R-05, R-06, R-07: after the deadline reconciliation voids (no query): {@code VOIDED} → T7 (stock released once,
     * {@code PaymentVoided}), {@code ALREADY_SUCCEEDED} → T4 (stock sold, never released), {@code ALREADY_FAILED} →
     * T5 with the provider's code. A missing record becomes a {@code VOIDED} tombstone → T7.
     */
    @ParameterizedTest(name = "[{index}] provider {0} -> void -> {1}")
    @MethodSource("r05r06r07Answers")
    void r05r06r07AfterTheDeadlineTheVoidAnswerIsApplied(String provider, String attemptStatus, String orderStatus,
            long onHand, long reserved, String providerStatus) {
        PendingOrder order = unknownOrder(2, true);
        if (!provider.equals("NONE")) {
            providerDecides(order, Scenario.valueOf(provider));
        }
        SpyGateway spy = new SpyGateway(gateway);

        runReconciliation(reconcilerWith(spy));

        assertThat(spy.voids()).isEqualTo(1);
        assertThat(spy.queries()).isZero();
        assertThat(spy.authorizes()).isZero();
        assertThat(reconcileRow(order.attemptId())).containsEntry("status", attemptStatus)
                .containsEntry("locked_by", null);
        assertThat(orderStatus(order.orderId())).isEqualTo(orderStatus);
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(onHand, reserved));
        assertThat(simulatedPayment(order.attemptId())).containsEntry("status", providerStatus);
        if (attemptStatus.equals("FAILED")) {
            assertThat(attempt(order.attemptId())).containsEntry("failure_code", "CARD_DECLINED");
        }
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * R-08: after the deadline, the provider is unreachable for 20 rounds: every void fails, the attempt stays
     * {@code UNKNOWN} with its stock reserved, every round reschedules the void {@code jitter(5 min)} later
     * (4–6 min), {@code reconcile_attempts} keeps counting and never releases the stock, and the attempt is overdue
     * (§6.10). When the provider is back, the next void decides.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void r08AnUnreachableProviderNeverReleasesTheStock() {
        PendingOrder order = unknownOrder(3, true);
        chaos.inject(Fault.DROP_REQUEST);

        for (int round = 1; round <= 20; round++) {
            makeDue(order.attemptId());
            assertThat(runReconciliation(applicationReconciler)).isEqualTo(1);
            Map<String, Object> row = reconcileRow(order.attemptId());
            assertThat(row).as("round %d", round).containsEntry("status", "UNKNOWN")
                    .containsEntry("reconcile_attempts", round).containsEntry("locked_by", null);
            assertThat(((Number) row.get("next_check_seconds")).doubleValue()).as("round %d", round)
                    .isBetween(239.9, 360.1);
            assertThat((String) row.get("last_reconcile_error")).startsWith("void: PaymentRequestNotSentException");
            assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(10, 3));
        }
        assertThat(overdueCount()).isEqualTo(1);
        assertThat(simulatedPayments()).isZero();
        invariantAssertions.assertAllStateInvariants();

        chaos.clear();
        makeDue(order.attemptId());
        runReconciliation(applicationReconciler);

        assertThat(attemptStatus(order.attemptId())).isEqualTo("VOIDED");
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(10, 0));
        assertThat(overdueCount()).isZero();
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * R-14: before the deadline, the provider has no record (the first request was dropped): {@code query} →
     * {@code NOT_FOUND} → lease renewed with the request counted → {@code authorize} with the same ID, amount and
     * currency → T4 / T5 by the scenario, or R1 for {@code HOLD}. {@code authorize_request_count} + 1, no void,
     * one row at the provider, the re-authorize counter + 1.
     */
    @ParameterizedTest(name = "[{index}] NOT_FOUND -> authorize {0} -> {1}")
    @MethodSource("r14Scenarios")
    void r14NotFoundBeforeTheDeadlineAuthorizesAgainWithTheSameId(String scenario, String attemptStatus,
            long onHand, long reserved) {
        PendingOrder order = pendingOrder(2);
        chaos.inject(Fault.DROP_REQUEST);
        runRound(applicationDispatcher);
        chaos.clear();
        assertThat(eventStatus(order.eventId())).isEqualTo("RETRY_SCHEDULED");
        jdbcClient.sql("UPDATE outbox_events SET status = 'PROCESSED', processed_at = clock_timestamp() WHERE id = :id")
                .param("id", order.eventId()).update();
        transitionToUnknownAsT6(order);
        simulator.overrideScenario(order.attemptId(), Scenario.valueOf(scenario), null);
        SpyGateway spy = new SpyGateway(gateway);
        double reauthorizeBefore = reauthorizeCount();

        runReconciliation(reconcilerWith(spy));

        assertThat(spy.queries()).isEqualTo(1);
        assertThat(spy.authorizes()).isEqualTo(1);
        assertThat(spy.voids()).isZero();
        assertThat(reauthorizeCount()).isEqualTo(reauthorizeBefore + 1);
        Map<String, Object> row = reconcileRow(order.attemptId());
        assertThat(row).containsEntry("status", attemptStatus).containsEntry("authorize_request_count", 2)
                .containsEntry("locked_by", null);
        if (attemptStatus.equals("UNKNOWN")) {
            assertThat(row).containsEntry("reconcile_attempts", 1)
                    .containsEntry("last_reconcile_error", "authorize after NOT_FOUND answered PENDING");
        }
        assertThat(simulatedPayments()).isEqualTo(1);
        assertThat(simulatedPayment(order.attemptId())).containsEntry("authorize_calls", 1)
                .containsEntry("amount", order.amount()).containsEntry("currency", "TRY");
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(onHand, reserved));
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * P-07 (reconciliation half): the handler got {@code PENDING} ({@code HOLD}) → T6; reconciliation keeps
     * rescheduling while the provider holds; once the test resolves the record, the next check applies T4 (or T5).
     */
    @ParameterizedTest
    @CsvSource({"SUCCEED, SUCCEEDED", "FAIL, FAILED"})
    void p07AHeldAuthorizationIsAppliedOnceTheProviderDecides(String outcome, String attemptStatus) {
        PendingOrder order = pendingOrder(1);
        simulator.overrideScenario(order.attemptId(), Scenario.HOLD, null);
        runRound(applicationDispatcher);
        assertThat(attemptStatus(order.attemptId())).isEqualTo("UNKNOWN");

        makeDue(order.attemptId());
        runReconciliation(applicationReconciler);
        assertThat(reconcileRow(order.attemptId())).containsEntry("status", "UNKNOWN")
                .containsEntry("reconcile_attempts", 1);

        simulator.resolve(order.attemptId(), Scenario.valueOf(outcome), null);
        makeDue(order.attemptId());
        runReconciliation(applicationReconciler);

        assertThat(attemptStatus(order.attemptId())).isEqualTo(attemptStatus);
        assertThat(simulatedPayment(order.attemptId())).containsEntry("authorize_calls", 1);
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * P-11 (c): the reconciliation {@code query} times out (the request is processed, its response lost) → R1:
     * {@code UNKNOWN}, the next check not after the deadline, the lease columns {@code NULL}, the reason recorded.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void p11cAQueryTimeoutIsRescheduled() {
        PendingOrder order = unknownOrder(1, false);
        providerDecides(order, Scenario.SUCCEED);
        chaos.inject(Fault.DROP_RESPONSE);

        runReconciliation(applicationReconciler);

        Map<String, Object> row = reconcileRow(order.attemptId());
        assertThat(row).containsEntry("status", "UNKNOWN").containsEntry("reconcile_attempts", 1)
                .containsEntry("before_deadline", true).containsEntry("locked_by", null)
                .containsEntry("locked_at", null).containsEntry("locked_until", null);
        assertThat((String) row.get("last_reconcile_error")).startsWith("query: PaymentOutcomeUnknownException");
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(10, 1));

        chaos.clear();
        makeDue(order.attemptId());
        runReconciliation(applicationReconciler);
        assertThat(attemptStatus(order.attemptId())).isEqualTo("SUCCEEDED");
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * §6.6 table, {@code INVALID_REQUEST} row (must never happen; a programming error): the provider knows the ID with
     * another amount → R1 with the reason, no transition, the stock stays reserved.
     */
    @Test
    void anInvalidRequestOnTheRepeatedAuthorizeIsRescheduledWithoutATransition() {
        PendingOrder order = unknownOrder(1, false);
        // The provider knows the ID with another amount; a spy answers the query NOT_FOUND, so the repeated
        // authorize (stored amount) meets that record.
        simulator.authorize(order.attemptId(), order.amount().add(BigDecimal.ONE), "TRY");
        SpyGateway spy = new SpyGateway(gateway).answeringQueryWith(new Query(QueryStatus.NOT_FOUND, null));

        runReconciliation(reconcilerWith(spy));

        assertThat(spy.authorizes()).isEqualTo(1);
        assertThat(reconcileRow(order.attemptId())).containsEntry("status", "UNKNOWN")
                .containsEntry("reconcile_attempts", 1).containsEntry("last_reconcile_error",
                        "authorize after NOT_FOUND answered INVALID_REQUEST: amount or currency differ from the first"
                                + " request");
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(10, 1));
        invariantAssertions.assertReservationOrderAndPaymentStatesAgree();
        invariantAssertions.assertReservedQuantityMatchesHoldingReservations();
    }

    /**
     * ADR-010 §5: the attempt's stored correlation ID is in the MDC while it is reconciled (and travels with the
     * provider call); an attempt without one gets a new ID; the MDC is empty after the round.
     */
    @Test
    void theAttemptsCorrelationIdIsInTheMdcDuringItsReconciliation() {
        PendingOrder withId = unknownOrder(1, false);
        PendingOrder withoutId = unknownOrder(1, false);
        jdbcClient.sql("UPDATE payment_attempts SET correlation_id = 'corr-reconcile-1' WHERE id = :id")
                .param("id", withId.attemptId()).update();
        List<String> seen = new CopyOnWriteArrayList<>();
        SpyGateway spy = new SpyGateway(gateway).beforeCall(() -> seen.add(MDC.get(CorrelationId.MDC_KEY)));
        PaymentReconciler reconciler = reconcilerWith(spy);

        assertThat(runReconciliation(reconciler)).isEqualTo(2);

        // Per attempt: query (NOT_FOUND) and authorize, both under the attempt's correlation ID.
        assertThat(seen).hasSize(4).doesNotContainNull();
        assertThat(seen.stream().filter(id -> id.equals("corr-reconcile-1"))).hasSize(2);
        assertThat(seen.stream().filter(id -> !id.equals("corr-reconcile-1")).distinct()).hasSize(1);
        assertThat(List.of(attemptStatus(withId.attemptId()), attemptStatus(withoutId.attemptId())))
                .containsOnly("SUCCEEDED");
    }

    /**
     * The claim takes only due, unleased {@code UNKNOWN} attempts (§6.6): not one due later, not one whose lease is
     * still valid, not a {@code PENDING} one; and a round stops at {@code max-per-poll} (20).
     */
    @Test
    void onlyDueUnleasedUnknownAttemptsAreClaimedAndARoundIsBounded() {
        PendingOrder notDue = unknownOrder(1, false);
        jdbcClient.sql("UPDATE payment_attempts SET next_reconcile_at = clock_timestamp() + interval '1 minute'"
                + " WHERE id = :id").param("id", notDue.attemptId()).update();
        PendingOrder leased = unknownOrder(1, false);
        jdbcClient.sql("""
                        UPDATE payment_attempts SET locked_by = 'other:token', locked_at = clock_timestamp(),
                               locked_until = clock_timestamp() + interval '30 seconds'
                         WHERE id = :id
                        """).param("id", leased.attemptId()).update();
        PendingOrder pending = pendingOrder(1);
        SpyGateway spy = new SpyGateway(gateway);

        assertThat(runReconciliation(reconcilerWith(spy))).isZero();
        assertThat(spy.calls()).isZero();
        assertThat(attemptStatus(pending.attemptId())).isEqualTo("PENDING");

        UUID productId = testData.createProductWithStock(30);
        UUID campaignId = testData.createActiveCampaign(productId, UNIT_PRICE);
        for (int i = 0; i < 25; i++) {
            makeUnknown(pendingOrder(productId, campaignId, 1, null), false);
        }
        assertThat(runReconciliation(reconcilerWith(spy))).isEqualTo(20);
        assertThat(runReconciliation(reconcilerWith(spy))).isEqualTo(5);
        assertThat(runReconciliation(reconcilerWith(spy))).isZero();
        assertThat(jdbcClient.sql("SELECT locked_by FROM payment_attempts WHERE id = :id")
                .param("id", leased.attemptId()).query(String.class).single()).isEqualTo("other:token");
        invariantAssertions.assertAllStateInvariants();
    }

    /** A T6-made attempt as the DROP_REQUEST path leaves it: dispatched, the provider never saw it. */
    private void transitionToUnknownAsT6(PendingOrder order) {
        jdbcClient.sql("""
                        UPDATE payment_attempts
                           SET status = 'UNKNOWN', reconcile_deadline_at = clock_timestamp() + interval '14 minutes',
                               next_reconcile_at = clock_timestamp() - interval '1 second'
                         WHERE id = :id
                        """).param("id", order.attemptId()).update();
        jdbcClient.sql("""
                        INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, schema_version, payload,
                                                   status, attempt_count, processed_at)
                        SELECT gen_random_uuid(), 'PAYMENT', id, 'PaymentOutcomeUnknown', 1,
                               jsonb_build_object('orderId', order_id::text, 'paymentAttemptId', id::text,
                                                  'reason', 'AUTHORIZE_TIMEOUT', 'reconcileDeadlineAt',
                                                  reconcile_deadline_at::text),
                               'PROCESSED', 1, clock_timestamp()
                          FROM payment_attempts WHERE id = :id
                        """).param("id", order.attemptId()).update();
    }
}
