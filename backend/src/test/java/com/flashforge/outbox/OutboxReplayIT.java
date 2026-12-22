package com.flashforge.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.payment.ReconciliationTestSupport;
import com.flashforge.payment.application.ClaimedAttempt;
import com.flashforge.payment.application.ReconciliationResult;
import com.flashforge.support.ApiClient;
import com.flashforge.support.InvariantAssertions.StockSnapshot;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * OUT-005 (O-08): the Admin replay of a dead-lettered outbox event through the API, logged in for real. Only a
 * {@code DEAD_LETTER} event is replayed, once; it goes back to {@code PENDING} with no attempts and no error, an
 * audit entry records who replayed what, and the dispatcher handles it again like a new event. The handler is
 * idempotent on its business key: a replayed {@code OrderCreated} whose attempt is past {@code PENDING} sends no
 * second {@code authorize}, also while reconciliation holds the attempt's lease.
 */
class OutboxReplayIT extends ReconciliationTestSupport {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PASSWORD = "admin-test-password";
    private static final String LAST_ERROR = "PaymentRequestNotSentException: the provider could not be reached";

    @LocalServerPort
    private int port;

    private ApiClient admin;
    private UUID adminId;

    @BeforeEach
    void logInAsAdmin() {
        adminId = testData.createUser("admin@example.test", "ADMIN", PASSWORD);
        admin = new ApiClient(port).login("admin@example.test", PASSWORD);
    }

    @AfterEach
    void closeClient() {
        admin.close();
    }

    /**
     * O-08 with A0: an {@code OrderCreated} that died before its first dispatch is replayed: {@code 200} with the
     * event back in the queue, the audit entry (actor, type, previous attempts and error, correlation ID); the next
     * dispatcher round pays the order once.
     */
    @Test
    void o08ADeadLetteredOrderCreatedIsReplayedAndThenPaid() {
        PendingOrder order = pendingOrder(2);
        deadLetter(order.eventId(), 11);

        HttpResponse<String> response = replay(order.eventId());

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = JSON.readTree(response.body());
        assertThat(body.get("eventId").asString()).isEqualTo(order.eventId().toString());
        assertThat(body.get("eventType").asString()).isEqualTo("OrderCreated");
        assertThat(body.get("status").asString()).isEqualTo("PENDING");
        assertThat(body.get("attemptCount").asInt()).isZero();
        Instant nextAttemptAt = Instant.parse(body.get("nextAttemptAt").asString());
        Map<String, Object> event = jdbcClient.sql("""
                        SELECT status, attempt_count, last_error, locked_by, next_attempt_at <= clock_timestamp() AS due
                          FROM outbox_events WHERE id = :id
                        """).param("id", order.eventId()).query().singleRow();
        assertThat(event).containsEntry("status", "PENDING").containsEntry("attempt_count", 0)
                .containsEntry("last_error", null).containsEntry("locked_by", null).containsEntry("due", true);
        assertThat(nextAttemptAt).isBefore(Instant.now().plusSeconds(60));
        Map<String, Object> entry = jdbcClient.sql("""
                        SELECT actor_user_id, action, entity_type, entity_id, correlation_id,
                               metadata ->> 'eventType' AS event_type,
                               metadata ->> 'previousAttemptCount' AS previous_attempt_count,
                               metadata ->> 'previousLastError' AS previous_last_error
                          FROM audit_logs
                        """).query().singleRow();
        assertThat(entry).containsEntry("actor_user_id", adminId)
                .containsEntry("action", "OUTBOX_EVENT_REPLAYED")
                .containsEntry("entity_type", "OUTBOX_EVENT")
                .containsEntry("entity_id", order.eventId())
                .containsEntry("event_type", "OrderCreated")
                .containsEntry("previous_attempt_count", "11")
                .containsEntry("previous_last_error", LAST_ERROR)
                .containsEntry("correlation_id", response.headers().firstValue("X-Correlation-ID").orElseThrow());

        assertThat(runRound(applicationDispatcher)).isPositive();

        assertThat(attempt(order.attemptId())).containsEntry("status", "SUCCEEDED")
                .containsEntry("authorize_request_count", 1);
        assertThat(event(order.eventId())).containsEntry("status", "PROCESSED").containsEntry("attempt_count", 1);
        assertThat(simulatedPayment(order.attemptId())).containsEntry("authorize_calls", 1);
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(8, 0));
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * A replayed {@code OrderCreated} whose attempt already succeeded: D0's gate changes nothing, no
     * {@code authorize}, no event, no stock change; the event is {@code PROCESSED}.
     */
    @Test
    void aReplayedOrderCreatedWhoseAttemptHasItsOutcomeSendsNoAuthorize() {
        PendingOrder order = pendingOrder(2);
        runRound(applicationDispatcher);
        assertThat(attemptStatus(order.attemptId())).isEqualTo("SUCCEEDED");
        deadLetter(order.eventId(), 11);
        HookedGateway handlerGateway = new HookedGateway(gateway);

        assertThat(replay(order.eventId()).statusCode()).isEqualTo(200);
        runRound(dispatcherWith(handlerWith(handlerGateway)));

        assertThat(handlerGateway.authorizeCalls()).isZero();
        assertThat(eventStatus(order.eventId())).isEqualTo("PROCESSED");
        assertThat(attempt(order.attemptId())).containsEntry("status", "SUCCEEDED")
                .containsEntry("authorize_request_count", 1);
        assertThat(paymentEvents(order.attemptId(), OutboxEventType.PAYMENT_SUCCEEDED)).isEqualTo(1);
        assertThat(simulatedPayment(order.attemptId())).containsEntry("authorize_calls", 1);
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(8, 0));
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * A replay while reconciliation holds the attempt's lease: the redelivered {@code OrderCreated} sends nothing and
     * does not touch the lease; the lease owner then reconciles as if no replay had happened.
     */
    @Test
    void aReplayDuringAReconciliationLeaseLeavesTheAttemptToItsOwner() {
        PendingOrder order = unknownOrder(1, false);
        deadLetter(order.eventId(), 11);
        ClaimedAttempt claim = claimAttempt(applicationReconciler);
        HookedGateway handlerGateway = new HookedGateway(gateway);

        assertThat(replay(order.eventId()).statusCode()).isEqualTo(200);
        assertThat(runRound(dispatcherWith(handlerWith(handlerGateway)))).isEqualTo(1);

        assertThat(handlerGateway.authorizeCalls()).isZero();
        assertThat(eventStatus(order.eventId())).isEqualTo("PROCESSED");
        assertThat(reconcileRow(order.attemptId())).containsEntry("status", "UNKNOWN")
                .containsEntry("locked_by", claim.leaseToken()).containsEntry("authorize_request_count", 1);

        assertThat(reconcile(applicationReconciler, claim)).isEqualTo(ReconciliationResult.SUCCEEDED);
        assertThat(attempt(order.attemptId())).containsEntry("status", "SUCCEEDED")
                .containsEntry("authorize_request_count", 2);
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(9, 0));
        invariantAssertions.assertAllStateInvariants();
    }

    /** A dead letter of a type without a handler is marked {@code PROCESSED} after its replay, as the catalog allows. */
    @Test
    void aReplayedEventWithoutAHandlerIsProcessed() {
        PendingOrder order = pendingOrder(1);
        runRound(applicationDispatcher);
        UUID succeeded = jdbcClient.sql("""
                        SELECT id FROM outbox_events WHERE aggregate_id = :id AND event_type = 'PaymentSucceeded'
                        """).param("id", order.attemptId()).query(UUID.class).single();
        runRound(applicationDispatcher);
        deadLetter(succeeded, 11);

        assertThat(replay(succeeded).statusCode()).isEqualTo(200);
        assertThat(runRound(applicationDispatcher)).isEqualTo(1);

        assertThat(event(succeeded)).containsEntry("status", "PROCESSED").containsEntry("attempt_count", 1);
        invariantAssertions.assertAllStateInvariants();
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "PROCESSING", "RETRY_SCHEDULED", "PROCESSED"})
    void onlyADeadLetterCanBeReplayed(String status) {
        PendingOrder order = pendingOrder(1);
        jdbcClient.sql("""
                        UPDATE outbox_events
                           SET status = :status, attempt_count = 3, last_error = 'x',
                               locked_by = CASE WHEN :status = 'PROCESSING' THEN 'other-worker' END,
                               locked_at = CASE WHEN :status = 'PROCESSING' THEN clock_timestamp() END,
                               locked_until = CASE WHEN :status = 'PROCESSING'
                                                   THEN clock_timestamp() + interval '30 seconds' END,
                               processed_at = CASE WHEN :status = 'PROCESSED' THEN clock_timestamp() END
                         WHERE id = :id
                        """).param("status", status).param("id", order.eventId()).update();
        Map<String, Object> before = event(order.eventId());

        assertProblem(replay(order.eventId()), 409, "EVENT_NOT_REPLAYABLE");

        assertThat(event(order.eventId())).isEqualTo(before);
        assertThat(auditEntries()).isZero();
    }

    @Test
    void aSecondReplayIsRefused() {
        PendingOrder order = pendingOrder(1);
        deadLetter(order.eventId(), 11);

        assertThat(replay(order.eventId()).statusCode()).isEqualTo(200);
        assertProblem(replay(order.eventId()), 409, "EVENT_NOT_REPLAYABLE");

        assertThat(event(order.eventId())).containsEntry("status", "PENDING").containsEntry("attempt_count", 0);
        assertThat(auditEntries()).isEqualTo(1);
    }

    /** Concurrent replays of one event: the row lock serializes them; exactly one is replayed and audited. */
    @Test
    void concurrentReplaysReplayTheEventOnce() throws Exception {
        PendingOrder order = pendingOrder(1);
        deadLetter(order.eventId(), 11);
        int requests = 8;
        CyclicBarrier start = new CyclicBarrier(requests);
        List<Future<HttpResponse<String>>> responses = new ArrayList<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < requests; i++) {
                responses.add(executor.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return replay(order.eventId());
                }));
            }
        }
        int replayed = 0;
        for (Future<HttpResponse<String>> response : responses) {
            HttpResponse<String> result = response.get();
            if (result.statusCode() == 200) {
                replayed++;
            } else {
                assertProblem(result, 409, "EVENT_NOT_REPLAYABLE");
            }
        }

        assertThat(replayed).isEqualTo(1);
        assertThat(auditEntries()).isEqualTo(1);
        assertThat(event(order.eventId())).containsEntry("status", "PENDING").containsEntry("attempt_count", 0);
    }

    @Test
    void anUnknownEventIsNotFoundAndAMalformedIdIsInvalid() {
        assertProblem(replay(UUID.randomUUID()), 404, "EVENT_NOT_FOUND");
        assertProblem(admin.post("/api/v1/admin/events/not-a-uuid/replay", null), 400, "VALIDATION_FAILED");
        assertThat(auditEntries()).isZero();
    }

    @Test
    void aReplayNeedsAnAdminSessionAndTheCsrfToken() {
        PendingOrder order = pendingOrder(1);
        deadLetter(order.eventId(), 11);
        String path = path(order.eventId());
        testData.createUser("customer@example.test", "CUSTOMER", PASSWORD);

        try (ApiClient customer = new ApiClient(port).login("customer@example.test", PASSWORD)) {
            assertProblem(customer.post(path, null), 403, "ACCESS_DENIED");
        }
        try (ApiClient anonymous = new ApiClient(port)) {
            anonymous.get("/api/v1/auth/csrf");
            assertProblem(anonymous.post(path, null), 401, "AUTHENTICATION_REQUIRED");
        }
        assertProblem(admin.postWithoutCsrf(path, ""), 403, "CSRF_TOKEN_INVALID");

        assertThat(event(order.eventId())).containsEntry("status", "DEAD_LETTER").containsEntry("attempt_count", 11);
        assertThat(auditEntries()).isZero();
    }

    /** Writes what the dispatcher leaves after the last allowed attempt (O-06). */
    private void deadLetter(UUID eventId, int attempts) {
        int changed = jdbcClient.sql("""
                        UPDATE outbox_events
                           SET status = 'DEAD_LETTER', attempt_count = :attempts, last_error = :lastError,
                               locked_by = NULL, locked_at = NULL, locked_until = NULL, processed_at = NULL
                         WHERE id = :id
                        """).param("attempts", attempts).param("lastError", LAST_ERROR).param("id", eventId).update();
        assertThat(changed).isEqualTo(1);
    }

    private HttpResponse<String> replay(UUID eventId) {
        return admin.post(path(eventId), null);
    }

    private static String path(UUID eventId) {
        return "/api/v1/admin/events/" + eventId + "/replay";
    }

    private long auditEntries() {
        return jdbcClient.sql("SELECT count(*) FROM audit_logs").query(Long.class).single();
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.body()).contains("\"code\":\"" + code + "\"");
    }
}
