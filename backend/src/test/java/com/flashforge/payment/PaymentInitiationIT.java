package com.flashforge.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.payment.application.PaymentGateway.QueryStatus;
import com.flashforge.paymentsimulator.ChaosPaymentGateway.Fault;
import com.flashforge.paymentsimulator.PaymentSimulator.Scenario;
import com.flashforge.support.ApiClient;
import com.flashforge.support.InvariantAssertions.StockSnapshot;
import com.flashforge.support.Repetitions;

import tools.jackson.databind.JsonNode;

/**
 * PAY-002 against a real PostgreSQL and the in-process simulator: the {@code OrderCreated} handler, run by the
 * application's outbox dispatcher, records the dispatch (D0), calls {@code authorize} and applies the outcome
 * ({@code Architecture.md} §6.3): T4, T5, T6 ({@code PENDING} answer: P-07; lost response: P-11 (a), O-12 timeout
 * part), T7, the request that was never sent (O-12, P-11 (b)), {@code INVALID_REQUEST}, a late success after a
 * timeout, a redelivery after completion, and the correlation ID chain from the HTTP request to the simulator
 * (O-11). After every outcome the invariants 1–5 of §6.0, the outcome events and the agreement with the provider
 * are checked. Lease races and crashes (O-15, O-16, P-02, P-06) are in {@link PaymentLeaseIT}; the transitions'
 * guards (L-01) in {@link PaymentTransitionsIT}; concurrent dispatch in {@link PaymentConcurrencyIT}.
 */
@ExtendWith(OutputCaptureExtension.class)
class PaymentInitiationIT extends PaymentTestSupport {

    @LocalServerPort
    private int port;

    /**
     * The handler is registered: {@code OrderCreated} is dispatchable now (no type waits for its handler any more),
     * and the lease rule is checked with the gateway timeout (3 s).
     */
    @Test
    void theOrderCreatedHandlerIsRegisteredAndNothingWaits() {
        assertThat(handlerRegistry.waitingTypes()).isEmpty();
        assertThat(handlerRegistry.handlerFor(OutboxEventType.ORDER_CREATED)).containsSame(applicationHandler);
        assertThat(applicationHandler.externalCallTimeout()).isEqualTo(Duration.ofSeconds(3));
    }

    /**
     * T4 with D0 (L-01's T4 and D0 parts): {@code SUCCEEDED} → attempt {@code SUCCEEDED} (dispatched once, no lease,
     * no failure code), order and reservation {@code CONFIRMED}, stock sold (10/2 → 8/0), one
     * {@code PaymentSucceeded} with the catalog payload and the event's correlation ID; the {@code OrderCreated}
     * event {@code PROCESSED} after one attempt; one simulator row with the attempt's amount.
     */
    @Test
    void t4ASucceededAuthorizationConfirmsTheOrderAndSellsTheStock() {
        UUID productId = testData.createProductWithStock(STOCK);
        PendingOrder order = pendingOrder(productId, testData.createActiveCampaign(productId, UNIT_PRICE), 2,
                "corr-t4");

        runRound(applicationDispatcher);

        Map<String, Object> attempt = attempt(order.attemptId());
        assertThat(attempt).containsEntry("status", "SUCCEEDED").containsEntry("failure_code", null)
                .containsEntry("authorize_request_count", 1).containsEntry("locked_by", null)
                .containsEntry("next_reconcile_at", null).containsEntry("reconcile_deadline_at", null);
        assertThat(attempt.get("authorization_started_at")).isNotNull();
        assertThat(orderStatus(order.orderId())).isEqualTo("CONFIRMED");
        assertThat(reservationStatus(order.reservationId())).isEqualTo("CONFIRMED");
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(8, 0));
        Map<String, Object> succeeded = paymentEvent(order.attemptId(), OutboxEventType.PAYMENT_SUCCEEDED);
        JsonNode payload = jsonMapper.readTree((String) succeeded.get("payload"));
        assertThat(payload.propertyNames()).containsExactlyInAnyOrder("orderId", "paymentAttemptId");
        assertThat(payload.get("orderId").asString()).isEqualTo(order.orderId().toString());
        assertThat(payload.get("paymentAttemptId").asString()).isEqualTo(order.attemptId().toString());
        assertThat(succeeded.get("correlation_id")).isEqualTo("corr-t4");
        assertThat(event(order.eventId())).containsEntry("status", "PROCESSED").containsEntry("attempt_count", 1)
                .containsEntry("locked_by", null).containsEntry("last_error", null);
        assertThat(simulatedPayment(order.attemptId())).containsEntry("status", "SUCCEEDED")
                .containsEntry("authorize_calls", 1).containsEntry("currency", "TRY");
        assertThat((BigDecimal) simulatedPayment(order.attemptId()).get("amount")).isEqualByComparingTo("299.80");
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * T5: a decline → attempt {@code FAILED} with the provider's code, order {@code PAYMENT_FAILED}, reservation
     * {@code RELEASED}, the stock released once (10/2 → 10/0), one {@code PaymentFailed} with the code.
     */
    @Test
    void t5ADeclinedAuthorizationFailsTheOrderAndReleasesTheStock() {
        PendingOrder order = pendingOrder(2);
        simulator.overrideScenario(order.attemptId(), Scenario.FAIL, "INSUFFICIENT_FUNDS");

        runRound(applicationDispatcher);

        assertThat(attempt(order.attemptId())).containsEntry("status", "FAILED")
                .containsEntry("failure_code", "INSUFFICIENT_FUNDS").containsEntry("authorize_request_count", 1);
        assertThat(orderStatus(order.orderId())).isEqualTo("PAYMENT_FAILED");
        assertThat(reservationStatus(order.reservationId())).isEqualTo("RELEASED");
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(10, 0));
        JsonNode payload = jsonMapper.readTree(
                (String) paymentEvent(order.attemptId(), OutboxEventType.PAYMENT_FAILED).get("payload"));
        assertThat(payload.propertyNames()).containsExactlyInAnyOrder("orderId", "paymentAttemptId", "failureCode");
        assertThat(payload.get("failureCode").asString()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(eventStatus(order.eventId())).isEqualTo("PROCESSED");
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * T7: the attempt was voided at the provider before its authorize arrived (tombstone) → {@code VOIDED} answer →
     * attempt {@code VOIDED} without a failure code, order {@code PAYMENT_FAILED}, reservation {@code RELEASED},
     * stock released once, one {@code PaymentVoided}; the simulator never authorized it.
     */
    @Test
    void t7AVoidedAnswerFailsTheOrderAsVoidedAndReleasesTheStock() {
        PendingOrder order = pendingOrder(1);
        simulator.voidPayment(order.attemptId());

        runRound(applicationDispatcher);

        assertThat(attempt(order.attemptId())).containsEntry("status", "VOIDED").containsEntry("failure_code", null);
        assertThat(orderStatus(order.orderId())).isEqualTo("PAYMENT_FAILED");
        assertThat(reservationStatus(order.reservationId())).isEqualTo("RELEASED");
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(10, 0));
        assertThat(paymentEvents(order.attemptId(), OutboxEventType.PAYMENT_VOIDED)).isEqualTo(1);
        assertThat(simulatedPayment(order.attemptId())).containsEntry("status", "VOIDED")
                .containsEntry("amount", null).containsEntry("authorize_calls", 1);
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * P-07 (handler part) and T6: a {@code HOLD} attempt answers {@code PENDING} → attempt {@code UNKNOWN} with
     * {@code reconcile_deadline_at = clock + 15 min} and {@code next_reconcile_at = clock + 30 s ± 20 %}; order,
     * reservation and stock unchanged (the stock stays reserved); one {@code PaymentOutcomeUnknown} with
     * {@code AUTHORIZE_TIMEOUT} and the stored deadline. After {@code resolve}, a query finds the decision:
     * applying it (T4/T5 from {@code UNKNOWN}) is reconciliation's job (PAY-003).
     */
    @Test
    void p07APendingAnswerMakesTheAttemptUnknownAndKeepsTheStockReserved() {
        PendingOrder order = pendingOrder(2);
        simulator.overrideScenario(order.attemptId(), Scenario.HOLD, null);

        runRound(applicationDispatcher);

        Map<String, Object> attempt = attempt(order.attemptId());
        assertThat(attempt).containsEntry("status", "UNKNOWN").containsEntry("authorize_request_count", 1)
                .containsEntry("locked_by", null).containsEntry("reconcile_attempts", 0);
        assertThat(((Number) attempt.get("deadline_seconds")).doubleValue()).isCloseTo(900, within(1.0));
        assertThat(((Number) attempt.get("first_check_seconds")).doubleValue()).isBetween(23.9, 36.1);
        assertThat(orderStatus(order.orderId())).isEqualTo("PENDING_PAYMENT");
        assertThat(reservationStatus(order.reservationId())).isEqualTo("PAYMENT_PENDING");
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(10, 2));
        JsonNode payload = jsonMapper.readTree(
                (String) paymentEvent(order.attemptId(), OutboxEventType.PAYMENT_OUTCOME_UNKNOWN).get("payload"));
        assertThat(payload.propertyNames()).containsExactlyInAnyOrder("orderId", "paymentAttemptId", "reason",
                "reconcileDeadlineAt");
        assertThat(payload.get("reason").asString()).isEqualTo("AUTHORIZE_TIMEOUT");
        assertThat(Instant.parse(payload.get("reconcileDeadlineAt").asString()))
                .isEqualTo(((OffsetDateTime) jdbcClient.sql(
                        "SELECT reconcile_deadline_at FROM payment_attempts WHERE id = :id")
                        .param("id", order.attemptId()).query(OffsetDateTime.class).single()).toInstant());
        assertThat(eventStatus(order.eventId())).isEqualTo("PROCESSED");
        invariantAssertions.assertAllStateInvariants();

        assertThat(simulator.resolve(order.attemptId(), Scenario.SUCCEED, null)).isTrue();
        assertThat(gateway.query(order.attemptId()).status()).isEqualTo(QueryStatus.SUCCEEDED);
        assertThat(attemptStatus(order.attemptId())).isEqualTo("UNKNOWN");
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * P-11 (a), O-12 (timeout part): the simulator commits the authorization but the response is lost → the client
     * times out → T6 in one transaction with the event's completion: attempt {@code UNKNOWN}, event
     * {@code PROCESSED} (not retried), one {@code PaymentOutcomeUnknown}, reservation {@code PAYMENT_PENDING}, order
     * {@code PENDING_PAYMENT}, stock reserved, no lease. A later query finds the real outcome.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void p11aALostResponseMakesTheAttemptUnknownInsteadOfRetrying() {
        PendingOrder order = pendingOrder(1);
        chaos.inject(Fault.DROP_RESPONSE);

        runRound(applicationDispatcher);

        assertThat(attempt(order.attemptId())).containsEntry("status", "UNKNOWN")
                .containsEntry("authorize_request_count", 1).containsEntry("locked_by", null)
                .containsEntry("locked_until", null);
        assertThat(event(order.eventId())).containsEntry("status", "PROCESSED").containsEntry("attempt_count", 1)
                .containsEntry("locked_by", null);
        assertThat(paymentEvents(order.attemptId(), OutboxEventType.PAYMENT_OUTCOME_UNKNOWN)).isEqualTo(1);
        assertThat(orderStatus(order.orderId())).isEqualTo("PENDING_PAYMENT");
        assertThat(reservationStatus(order.reservationId())).isEqualTo("PAYMENT_PENDING");
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(10, 1));
        assertThat(simulatedPayment(order.attemptId())).containsEntry("status", "SUCCEEDED");
        invariantAssertions.assertAllStateInvariants();

        chaos.clear();
        assertThat(gateway.query(order.attemptId()).status()).isEqualTo(QueryStatus.SUCCEEDED);
    }

    /**
     * O-12 and P-11 (b): the request never reached the provider → no transition and no
     * {@code PaymentOutcomeUnknown}: the attempt stays {@code PENDING} with its dispatch recorded, the event is
     * {@code RETRY_SCHEDULED} with backoff and no lease. The retry dispatches again (count 2, same start time) and
     * applies T4 once.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void o12ARequestThatWasNotSentIsRetriedAndTheRetryCompletesThePayment() {
        PendingOrder order = pendingOrder(1);
        chaos.inject(Fault.DROP_REQUEST);

        runRound(applicationDispatcher);

        Map<String, Object> attempt = attempt(order.attemptId());
        assertThat(attempt).containsEntry("status", "PENDING").containsEntry("authorize_request_count", 1);
        OffsetDateTime firstDispatch = authorizationStartedAt(order.attemptId());
        assertThat(firstDispatch).isNotNull();
        assertThat(event(order.eventId())).containsEntry("status", "RETRY_SCHEDULED")
                .containsEntry("attempt_count", 1).containsEntry("locked_by", null).containsEntry("locked_until", null);
        assertThat((String) event(order.eventId()).get("last_error")).contains("PaymentRequestNotSentException");
        assertThat(jdbcClient.sql("SELECT next_attempt_at > clock_timestamp() + interval '7 seconds'"
                + " FROM outbox_events WHERE id = :id").param("id", order.eventId()).query(Boolean.class).single())
                .isTrue();
        assertThat(paymentEvents(order.attemptId(), OutboxEventType.PAYMENT_OUTCOME_UNKNOWN)).isZero();
        assertThat(simulatedPayment(order.attemptId())).isEmpty();
        invariantAssertions.assertAllStateInvariants();

        chaos.clear();
        jdbcClient.sql("UPDATE outbox_events SET next_attempt_at = clock_timestamp() WHERE id = :id")
                .param("id", order.eventId()).update();
        runRound(applicationDispatcher);

        assertThat(attempt(order.attemptId())).containsEntry("status", "SUCCEEDED")
                .containsEntry("authorize_request_count", 2);
        assertThat(authorizationStartedAt(order.attemptId())).isEqualTo(firstDispatch);
        assertThat(event(order.eventId())).containsEntry("status", "PROCESSED").containsEntry("attempt_count", 2);
        assertThat(simulatedPayment(order.attemptId())).containsEntry("authorize_calls", 1);
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * {@code INVALID_REQUEST} (§6.3): the provider knows the attempt with another amount → a programming error, not
     * retried: the event goes to {@code DEAD_LETTER} at once (metric), the attempt stays {@code PENDING} with its
     * dispatch recorded (T6' takes over, PAY-004), no outcome event, the provider's row unchanged.
     */
    @Test
    void anInvalidRequestDeadLettersTheEventWithoutATransition() {
        PendingOrder order = pendingOrder(1);
        simulator.authorize(order.attemptId(), new BigDecimal("1.00"), "TRY");
        double deadLettersBefore = deadLetterCount();

        runRound(applicationDispatcher);

        assertThat(event(order.eventId())).containsEntry("status", "DEAD_LETTER").containsEntry("attempt_count", 1);
        assertThat((String) event(order.eventId()).get("last_error")).contains("INVALID_REQUEST");
        assertThat(deadLetterCount()).isEqualTo(deadLettersBefore + 1);
        assertThat(attempt(order.attemptId())).containsEntry("status", "PENDING")
                .containsEntry("authorize_request_count", 1);
        assertThat(jdbcClient.sql("SELECT count(*) FROM outbox_events WHERE aggregate_type = 'PAYMENT'")
                .query(Long.class).single()).isZero();
        assertThat(simulatedPayment(order.attemptId())).containsEntry("authorize_calls", 1);
        assertThat((BigDecimal) simulatedPayment(order.attemptId()).get("amount")).isEqualByComparingTo("1.00");
        invariantAssertions.assertReservationOrderAndPaymentStatesAgree();
        invariantAssertions.assertReservedQuantityMatchesHoldingReservations();
    }

    /**
     * A late success after a timeout (ADR-006 §6, §6.5.1 A4): the authorize is held on the network past the client
     * timeout → T6; then it reaches the simulator, which authorizes. The attempt stays {@code UNKNOWN} and its stock
     * reserved — nothing is released or sold without a definite outcome; reconciliation's query (PAY-003) will find
     * {@code SUCCEEDED} and apply T4. Money is never taken from an order that ends {@code PAYMENT_FAILED}.
     */
    @Test
    void aSuccessThatArrivesAfterTheTimeoutLeavesTheAttemptUnknownForReconciliation() {
        PendingOrder order = pendingOrder(2);
        chaos.inject(Fault.DELAY_REQUEST);

        runRound(applicationDispatcher);

        assertThat(attemptStatus(order.attemptId())).isEqualTo("UNKNOWN");
        assertThat(simulatedPayment(order.attemptId())).isEmpty();

        chaos.clear();
        chaos.releaseDelayedRequests();
        assertThat(chaos.delayedResponses()).hasSize(1);
        assertThat(chaos.delayedResponses().getFirst().join()).hasToString("Authorization[status=SUCCEEDED,"
                + " failureCode=null]");

        assertThat(simulatedPayment(order.attemptId())).containsEntry("status", "SUCCEEDED");
        assertThat(attemptStatus(order.attemptId())).isEqualTo("UNKNOWN");
        assertThat(orderStatus(order.orderId())).isEqualTo("PENDING_PAYMENT");
        assertThat(reservationStatus(order.reservationId())).isEqualTo("PAYMENT_PENDING");
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(10, 2));
        assertThat(gateway.query(order.attemptId()).status()).isEqualTo(QueryStatus.SUCCEEDED);
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * A redelivery of an event whose attempt already has its outcome (e.g. an Admin replay, OUT-005, emulated by
     * putting the event back to {@code PENDING}): D0's guard changes nothing, {@code authorize} is not sent (the
     * dispatch count and the provider's request count stay 1), no event, no stock change; the event is
     * {@code PROCESSED} again.
     */
    @Test
    void aRedeliveryAfterTheOutcomeSendsNoSecondAuthorize() {
        PendingOrder order = pendingOrder(2);
        runRound(applicationDispatcher);
        assertThat(attemptStatus(order.attemptId())).isEqualTo("SUCCEEDED");
        long eventsBefore = jdbcClient.sql("SELECT count(*) FROM outbox_events").query(Long.class).single();

        jdbcClient.sql("""
                        UPDATE outbox_events SET status = 'PENDING', processed_at = NULL, attempt_count = 0,
                               next_attempt_at = clock_timestamp()
                         WHERE id = :id
                        """).param("id", order.eventId()).update();
        runRound(applicationDispatcher);

        assertThat(event(order.eventId())).containsEntry("status", "PROCESSED").containsEntry("attempt_count", 1);
        assertThat(attempt(order.attemptId())).containsEntry("status", "SUCCEEDED")
                .containsEntry("authorize_request_count", 1);
        assertThat(simulatedPayment(order.attemptId())).containsEntry("authorize_calls", 1);
        assertThat(jdbcClient.sql("SELECT count(*) FROM outbox_events").query(Long.class).single())
                .isEqualTo(eventsBefore);
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(8, 0));
        invariantAssertions.assertAllStateInvariants();
    }

    /** A payload without a readable {@code paymentAttemptId} cannot ever succeed: {@code DEAD_LETTER}, no D0. */
    @Test
    void anUnreadablePayloadIsDeadLettered() {
        UUID eventId = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, schema_version, payload,
                                                   status, next_attempt_at)
                        VALUES (:id, 'ORDER', gen_random_uuid(), 'OrderCreated', 1, '{"paymentAttemptId":"x"}'::jsonb,
                                'PENDING', clock_timestamp())
                        """).param("id", eventId).update();

        runRound(applicationDispatcher);

        assertThat(event(eventId)).containsEntry("status", "DEAD_LETTER");
        assertThat(simulatedPayments()).isZero();
    }

    /** An attempt that does not exist: D0 changes nothing, nothing is sent, the event is dead-lettered. */
    @Test
    void anEventForAnUnknownAttemptIsDeadLetteredWithoutAuthorize() {
        UUID eventId = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, schema_version, payload,
                                                   status, next_attempt_at)
                        VALUES (:id, 'ORDER', gen_random_uuid(), 'OrderCreated', 1,
                                jsonb_build_object('paymentAttemptId', gen_random_uuid()::text), 'PENDING',
                                clock_timestamp())
                        """).param("id", eventId).update();

        runRound(applicationDispatcher);

        assertThat(event(eventId)).containsEntry("status", "DEAD_LETTER");
        assertThat((String) event(eventId).get("last_error")).contains("does not exist");
        assertThat(simulatedPayments()).isZero();
    }

    /**
     * The whole chain over HTTP: reservation and order requests (T1, T2), then the dispatcher's round pays the order
     * (T4). O-11 with the simulator part: the request's correlation ID is stored with {@code OrderCreated}, is on
     * the handler's and the simulator's log lines (the simulator runs on the gateway client's thread) and on the
     * {@code PaymentSucceeded} event.
     */
    @Test
    void o11TheCorrelationIdOfTheOrderRequestReachesTheSimulator(CapturedOutput output) {
        testData.createUser("payer@example.test", "CUSTOMER", "customer-test-password");
        UUID productId = testData.createProductWithStock(STOCK);
        UUID campaignId = testData.createActiveCampaign(productId, UNIT_PRICE);
        UUID orderId;
        try (ApiClient customer = new ApiClient(port).login("payer@example.test", "customer-test-password")) {
            HttpResponse<String> reservation = customer.post("/api/v1/reservations", "{\"campaignId\":\""
                    + campaignId + "\",\"items\":[{\"productId\":\"" + productId + "\",\"quantity\":1}]}",
                    "Idempotency-Key", "key-pay-reservation", "X-Correlation-ID", "corr-pay-reservation");
            assertThat(reservation.statusCode()).as(reservation.body()).isEqualTo(201);
            String reservationId = jsonMapper.readTree(reservation.body()).get("reservationId").asString();
            HttpResponse<String> order = customer.post("/api/v1/orders", "{\"reservationId\":\"" + reservationId
                    + "\"}", "Idempotency-Key", "key-pay-order", "X-Correlation-ID", "corr-o11-pay");
            assertThat(order.statusCode()).as(order.body()).isEqualTo(201);
            orderId = UUID.fromString(jsonMapper.readTree(order.body()).get("orderId").asString());
        }
        UUID attemptId = jdbcClient.sql("SELECT id FROM payment_attempts WHERE order_id = :id").param("id", orderId)
                .query(UUID.class).single();

        runRound(applicationDispatcher);

        assertThat(attemptStatus(attemptId)).isEqualTo("SUCCEEDED");
        assertThat(jdbcClient.sql("SELECT correlation_id FROM outbox_events WHERE event_type = 'OrderCreated'")
                .query(String.class).single()).isEqualTo("corr-o11-pay");
        assertThat(paymentEvent(attemptId, OutboxEventType.PAYMENT_SUCCEEDED).get("correlation_id"))
                .isEqualTo("corr-o11-pay");
        assertThat(output.getAll()).containsPattern("\\[corr-o11-pay\\] .*Authorize of payment attempt " + attemptId
                + " answered SUCCEEDED");
        assertThat(output.getAll()).containsPattern("\\[corr-o11-pay\\] .*Simulator authorize " + attemptId
                + " -> SUCCEEDED");
        invariantAssertions.assertAllStateInvariants();
        invariantAssertions.assertEveryReservationHasExactlyOneCreatedEvent();
    }
}
