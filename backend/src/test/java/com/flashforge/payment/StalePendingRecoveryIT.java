package com.flashforge.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.stream.Stream;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.flashforge.outbox.application.ClaimedOutboxEvent;
import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.payment.application.PaymentAttemptTransitions.StaleRecoveryOutcome;
import com.flashforge.payment.application.PaymentInitiationHandler;
import com.flashforge.paymentsimulator.ChaosPaymentGateway.Fault;
import com.flashforge.paymentsimulator.PaymentSimulator.Scenario;
import com.flashforge.support.InvariantAssertions.StockSnapshot;
import com.flashforge.support.Repetitions;
import com.flashforge.support.WorkerThread;

import io.micrometer.core.instrument.Gauge;

/**
 * PAY-004 against a real PostgreSQL ({@code TestingStrategy.md} §3.4.3): T6' takes only dispatched attempts that
 * stayed {@code PENDING} for 5 minutes since {@code authorization_started_at} and hands them to reconciliation at
 * once; attempts that were never dispatched are never touched, however old (P-08). The recovery paths P-01, P-04,
 * P-10 (b) and (c) end in exactly one terminal transition and one provider record, and the races of §6.5.2 with D0
 * are decided by the row lock both ways. No {@code Thread.sleep}: dispatch times are moved relative to the database
 * clock, and a test hook holds a transaction at the exact point.
 */
class StalePendingRecoveryIT extends ReconciliationTestSupport {

    /** P-04 rows, each {@link Repetitions#CHAOS} times (TEST-009). */
    static Stream<Arguments> p04Scenarios() {
        return Repetitions.times(Repetitions.CHAOS, Arguments.of("SUCCEED", "SUCCEEDED", 9L),
                Arguments.of("FAIL", "FAILED", 10L));
    }

    /** P-10 (b) and (c), each {@link Repetitions#CHAOS} times (TEST-009); (a) is P-02 in {@code PaymentLeaseIT}. */
    static Stream<Arguments> p10Variants() {
        return Repetitions.times(Repetitions.CHAOS, Arguments.of("b", "SUCCEEDED", 1, 0, 1),
                Arguments.of("c", "NOT_FOUND", 1, 1, 1));
    }

    /**
     * T6': a dispatched attempt whose request was never sent (the event is retrying), first dispatched 6 minutes ago
     * → {@code UNKNOWN}, deadline 15 min, next check now; one {@code PaymentOutcomeUnknown} ({@code STALE_PENDING})
     * carrying the attempt's correlation ID; order, reservation and stock unchanged; the counter + 1.
     */
    @Test
    void aStaleDispatchedAttemptBecomesUnknownAndIsDueAtOnce() {
        PendingOrder order = retryingOrder(2, "corr-stale-1");
        dispatchedMinutesAgo(order.attemptId(), 6);
        double recoveredBefore = staleRecoveredCount();

        assertThat(runStalePendingRecovery()).isEqualTo(1);

        Map<String, Object> attempt = attempt(order.attemptId());
        assertThat(attempt).containsEntry("status", "UNKNOWN").containsEntry("locked_by", null)
                .containsEntry("authorize_request_count", 1);
        assertThat(((Number) attempt.get("deadline_seconds")).doubleValue()).isBetween(899.0, 901.0);
        assertThat(((Number) attempt.get("first_check_seconds")).doubleValue()).isBetween(-0.01, 0.5);
        Map<String, Object> unknown = paymentEvent(order.attemptId(), OutboxEventType.PAYMENT_OUTCOME_UNKNOWN);
        assertThat(unknown).containsEntry("correlation_id", "corr-stale-1").containsEntry("status", "PENDING");
        assertThat((String) unknown.get("payload")).contains("\"reason\": \"STALE_PENDING\"");
        assertThat(staleRecoveredCount()).isEqualTo(recoveredBefore + 1);
        assertThat(orderStatus(order.orderId())).isEqualTo("PENDING_PAYMENT");
        assertThat(reservationStatus(order.reservationId())).isEqualTo("PAYMENT_PENDING");
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(10, 2));
        assertThat(runStalePendingRecovery()).isZero();
        invariantAssertions.assertAllStateInvariants();
    }

    /** P-05: a dispatch younger than 5 minutes is left alone; so is a terminal or {@code UNKNOWN} attempt. */
    @Test
    void p05AYoungDispatchIsNotTouched() {
        PendingOrder young = retryingOrder(1, null);
        dispatchedMinutesAgo(young.attemptId(), 4);
        PendingOrder unknown = unknownOrder(1, false);
        Map<String, Object> before = attempt(young.attemptId());

        assertThat(runStalePendingRecovery()).isZero();

        assertThat(attempt(young.attemptId())).isEqualTo(before);
        assertThat(paymentEvents(young.attemptId(), OutboxEventType.PAYMENT_OUTCOME_UNKNOWN)).isZero();
        assertThat(paymentEvents(unknown.attemptId(), OutboxEventType.PAYMENT_OUTCOME_UNKNOWN)).isEqualTo(1);
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * P-08: an outbox backlog of 10 minutes is not mistaken for a stale payment. The attempt was never dispatched
     * ({@code authorization_started_at NULL}); its creation and its {@code OrderCreated} are moved 10 minutes back.
     * T6' and reconciliation run several rounds and touch nothing: still {@code PENDING}, no
     * {@code PaymentOutcomeUnknown}, no provider call; the not-dispatched gauge reads at least 600 s. When the outbox
     * runs, D0 → one {@code authorize} → T4; the stock was reserved all along and is sold once.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void p08AnOutboxBacklogIsNeverVoided() {
        PendingOrder order = pendingOrder(2);
        jdbcClient.sql("UPDATE payment_attempts SET created_at = clock_timestamp() - interval '10 minutes'"
                + " WHERE id = :id").param("id", order.attemptId()).update();
        jdbcClient.sql("UPDATE outbox_events SET next_attempt_at = clock_timestamp() - interval '10 minutes',"
                + " created_at = clock_timestamp() - interval '10 minutes' WHERE id = :id")
                .param("id", order.eventId()).update();
        Map<String, Object> before = attempt(order.attemptId());
        SpyGateway spy = new SpyGateway(gateway);

        for (int round = 0; round < 3; round++) {
            assertThat(runStalePendingRecovery()).isZero();
            assertThat(runReconciliation(reconcilerWith(spy))).isZero();
        }

        assertThat(attempt(order.attemptId())).isEqualTo(before);
        assertThat(paymentEvents(order.attemptId(), OutboxEventType.PAYMENT_OUTCOME_UNKNOWN)).isZero();
        assertThat(spy.calls()).isZero();
        assertThat(simulatedPayments()).isZero();
        assertThat(notDispatchedGauge()).isGreaterThanOrEqualTo(600.0);
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(10, 2));

        runRound(applicationDispatcher);

        assertThat(attempt(order.attemptId())).containsEntry("status", "SUCCEEDED")
                .containsEntry("authorize_request_count", 1);
        assertThat(simulatedPayment(order.attemptId())).containsEntry("authorize_calls", 1);
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(8, 0));
        runStalePendingRecovery();
        assertThat(notDispatchedGauge()).isZero();
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * P-01: dispatched but not decided, the event still retrying: T6' → {@code UNKNOWN} ({@code STALE_PENDING}). When
     * the event is then handled, D0's gate changes nothing: no {@code authorize}, the event {@code PROCESSED}.
     * Reconciliation: {@code query} → {@code NOT_FOUND} → the same ID again before the deadline → T4; no void.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void p01ARetryingDispatchIsRecoveredAndReconciledWithoutAVoid() {
        PendingOrder order = retryingOrder(1, null);
        dispatchedMinutesAgo(order.attemptId(), 6);

        assertThat(runStalePendingRecovery()).isEqualTo(1);
        makeEventDue(order.eventId());
        HookedGateway handlerGateway = new HookedGateway(gateway);
        runRound(dispatcherWith(handlerWith(handlerGateway)));

        assertThat(handlerGateway.authorizeCalls()).isZero();
        assertThat(eventStatus(order.eventId())).isEqualTo("PROCESSED");
        assertThat(attempt(order.attemptId())).containsEntry("status", "UNKNOWN")
                .containsEntry("authorize_request_count", 1);

        SpyGateway reconciliationGateway = new SpyGateway(gateway);
        assertThat(runReconciliation(reconcilerWith(reconciliationGateway))).isEqualTo(1);

        assertThat(reconciliationGateway.queries()).isEqualTo(1);
        assertThat(reconciliationGateway.authorizes()).isEqualTo(1);
        assertThat(reconciliationGateway.voids()).isZero();
        assertThat(attempt(order.attemptId())).containsEntry("status", "SUCCEEDED")
                .containsEntry("authorize_request_count", 2);
        assertThat(simulatedPayments()).isEqualTo(1);
        assertThat(paymentEvents(order.attemptId(), OutboxEventType.PAYMENT_SUCCEEDED)).isEqualTo(1);
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * P-04: the provider cannot be reached on any of the 10 attempts (D0 committed every time) → {@code DEAD_LETTER}.
     * The attempt does not stay {@code PENDING} for ever: T6' → {@code UNKNOWN}; with the provider back,
     * reconciliation's repeated {@code authorize} decides it (T4, or T5 by the scenario).
     */
    @ParameterizedTest(name = "[{index}] P-04 {0} -> {1}")
    @MethodSource("p04Scenarios")
    void p04ADeadLetteredDispatchIsRecovered(String scenario, String attemptStatus, long onHand) {
        PendingOrder order = pendingOrder(1);
        simulator.overrideScenario(order.attemptId(), Scenario.valueOf(scenario), null);
        chaos.inject(Fault.DROP_REQUEST);
        for (int attempt = 1; attempt <= retryPolicy.maxAttempts(); attempt++) {
            runRound(applicationDispatcher);
            makeEventDue(order.eventId());
        }
        chaos.clear();
        assertThat(event(order.eventId())).containsEntry("status", "DEAD_LETTER").containsEntry("attempt_count", 10);
        assertThat(attempt(order.attemptId())).containsEntry("status", "PENDING")
                .containsEntry("authorize_request_count", 10);
        dispatchedMinutesAgo(order.attemptId(), 6);

        assertThat(runStalePendingRecovery()).isEqualTo(1);
        runReconciliation(applicationReconciler);

        assertThat(attempt(order.attemptId())).containsEntry("status", attemptStatus)
                .containsEntry("authorize_request_count", 11);
        assertThat(simulatedPayment(order.attemptId())).containsEntry("authorize_calls", 1);
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(onHand, 0));
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * P-10 (b): the provider authorized ({@code SUCCEED}), then the worker died before the outcome transaction; the
     * event is dead-lettered and the dispatch is 5 minutes old. T6' → {@code UNKNOWN} → {@code query} →
     * {@code SUCCEEDED} → T4. (c): the request never reached the provider ({@code DROP_REQUEST}), same crash, deadline
     * in the future → T6' → {@code query} → {@code NOT_FOUND} → the same ID again → T4; no void before the deadline.
     * Each: one provider record, one terminal transition, invariants hold.
     */
    @ParameterizedTest(name = "[{index}] P-10 ({0})")
    @MethodSource("p10Variants")
    void p10ACrashAfterTheRequestIsRecoveredSafely(String variant, String providerSeen, int queries, int authorizes,
            int providerCalls) {
        PendingOrder order = pendingOrder(2);
        if (variant.equals("c")) {
            chaos.inject(Fault.DROP_REQUEST);
        }
        ClaimedOutboxEvent claim = claimOrderCreated();
        PaymentInitiationHandler crashingHandler = handlerWith(new HookedGateway(gateway).afterAuthorize(() -> {
            throw new SimulatedCrash();
        }));
        assertThatThrownBy(() -> WorkerThread.call(workerTaskScheduler, () -> {
            crashingHandler.handle(claim);
            return null;
        })).isInstanceOf(SimulatedCrash.class);
        chaos.clear();
        assertThat(gateway.query(order.attemptId()).status().name()).isEqualTo(providerSeen);
        jdbcClient.sql("""
                        UPDATE outbox_events SET status = 'DEAD_LETTER', locked_by = NULL, locked_at = NULL,
                               locked_until = NULL, last_error = 'SimulatedCrash'
                         WHERE id = :id
                        """).param("id", order.eventId()).update();
        dispatchedMinutesAgo(order.attemptId(), 5);
        SpyGateway spy = new SpyGateway(gateway);

        assertThat(runStalePendingRecovery()).isEqualTo(1);
        runReconciliation(reconcilerWith(spy));

        assertThat(spy.queries()).isEqualTo(queries);
        assertThat(spy.authorizes()).isEqualTo(authorizes);
        assertThat(spy.voids()).isZero();
        assertThat(attemptStatus(order.attemptId())).isEqualTo("SUCCEEDED");
        assertThat(simulatedPayments()).isEqualTo(1);
        assertThat(simulatedPayment(order.attemptId())).containsEntry("authorize_calls", providerCalls);
        assertThat(paymentEvents(order.attemptId(), OutboxEventType.PAYMENT_SUCCEEDED)).isEqualTo(1);
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(8, 0));
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * §6.5.2 race rule 1, T6' first: T6' has locked the attempt (its transaction is held open by a test hook) when a
     * redelivery's D0 arrives; D0 waits for the row lock, and after T6' commits its gate changes nothing: no
     * {@code authorize}, no dispatch counted, the event {@code PROCESSED}.
     */
    @Test
    void whileT6PrimeHoldsTheAttemptD0WaitsAndThenSendsNothing() {
        PendingOrder order = retryingOrder(1, null);
        dispatchedMinutesAgo(order.attemptId(), 6);
        makeEventDue(order.eventId());
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<StaleRecoveryOutcome> recovery = WorkerThread.submit(workerTaskScheduler,
                () -> transitions.recoverNextStalePending(paymentProperties.stalePendingThreshold(), List.of(),
                        (attemptId, correlationId) -> {
                            locked.countDown();
                            await(release);
                        }));
        await(locked);
        HookedGateway handlerGateway = new HookedGateway(gateway);
        Future<Integer> round = WorkerThread.submit(workerTaskScheduler,
                () -> dispatcherWith(handlerWith(handlerGateway)).runOnce());

        awaitOneSessionWaitingForALock("%authorization_started_at = COALESCE%");
        release.countDown();

        assertThat(WorkerThread.await(recovery, 30)).isEqualTo(StaleRecoveryOutcome.RECOVERED);
        // The round also takes the PaymentOutcomeUnknown event T6' appended, if it is visible by then.
        assertThat(WorkerThread.await(round, 30)).isBetween(1, 2);
        assertThat(handlerGateway.authorizeCalls()).isZero();
        assertThat(attempt(order.attemptId())).containsEntry("status", "UNKNOWN")
                .containsEntry("authorize_request_count", 1);
        assertThat(eventStatus(order.eventId())).isEqualTo("PROCESSED");
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * §6.5.2, D0 first: while a D0 transaction holds the attempt, T6''s scan passes it over without waiting
     * ({@code SKIP LOCKED}); after D0 commits, {@code authorization_started_at} keeps the first dispatch.
     */
    @Test
    void whileD0HoldsTheAttemptT6PrimeSkipsIt() {
        PendingOrder order = retryingOrder(1, null);
        dispatchedMinutesAgo(order.attemptId(), 6);
        Object firstDispatch = attempt(order.attemptId()).get("authorization_started_at");
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<Object> d0 = WorkerThread.submit(workerTaskScheduler, () -> {
            TransactionTemplate template = new TransactionTemplate(transactionManager);
            template.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
            return template.execute(status -> {
                assertThat(transitions.recordDispatch(order.attemptId())).isPresent();
                locked.countDown();
                await(release);
                return null;
            });
        });
        await(locked);

        StaleRecoveryOutcome outcome = WorkerThread.call(workerTaskScheduler, () -> transitions
                .recoverNextStalePending(paymentProperties.stalePendingThreshold(), List.of(), (id, cid) -> {
                }));

        assertThat(outcome).isEqualTo(StaleRecoveryOutcome.NONE_DUE);
        release.countDown();
        WorkerThread.await(d0, 30);
        assertThat(attempt(order.attemptId())).containsEntry("status", "PENDING")
                .containsEntry("authorize_request_count", 2).containsEntry("authorization_started_at", firstDispatch);
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * A pending order whose first dispatch was recorded but whose request was not sent ({@code DROP_REQUEST}): attempt
     * {@code PENDING} with {@code authorization_started_at}, {@code OrderCreated} {@code RETRY_SCHEDULED}.
     */
    private PendingOrder retryingOrder(int quantity, String correlationId) {
        UUID productId = testData.createProductWithStock(STOCK);
        PendingOrder order = pendingOrder(productId, testData.createActiveCampaign(productId, UNIT_PRICE), quantity,
                correlationId);
        chaos.inject(Fault.DROP_REQUEST);
        runRound(applicationDispatcher);
        chaos.clear();
        assertThat(eventStatus(order.eventId())).isEqualTo("RETRY_SCHEDULED");
        assertThat(attempt(order.attemptId())).containsEntry("status", "PENDING")
                .containsEntry("authorize_request_count", 1);
        return order;
    }

    private double notDispatchedGauge() {
        Gauge gauge = meterRegistry.find("flashforge.payment.not.dispatched.oldest.age.seconds").gauge();
        assertThat(gauge).isNotNull();
        return gauge.value();
    }

    private void awaitOneSessionWaitingForALock(String queryPattern) {
        Awaitility.await().atMost(Duration.ofSeconds(5)).pollInterval(Duration.ofMillis(5))
                .until(() -> jdbcClient.sql("""
                                SELECT count(*) FROM pg_stat_activity
                                 WHERE datname = current_database() AND wait_event_type = 'Lock'
                                   AND query LIKE :pattern
                                """).param("pattern", queryPattern).query(Long.class).single() == 1);
    }
}
