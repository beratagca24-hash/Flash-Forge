package com.flashforge.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.OffsetDateTime;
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
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.payment.application.ClaimedAttempt;
import com.flashforge.payment.application.ReconciliationResult;
import com.flashforge.paymentsimulator.PaymentSimulator.Scenario;
import com.flashforge.support.ApiClient;
import com.flashforge.support.InvariantAssertions.StockSnapshot;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * OPS-005 ({@code Architecture.md} §6.10, {@code ApiSpecification.md} §5): {@code POST
 * /admin/payments/{paymentAttemptId}/reconcile} over real HTTP, logged in for real. The manual trigger claims the
 * attempt with the worker's lease and token rules, writes {@code PAYMENT_RECONCILE_TRIGGERED} in the claim's
 * transaction and reconciles through the worker's own path: before the deadline {@code query} (and after
 * {@code NOT_FOUND} {@code authorize} with the same ID), after it {@code void}; the outcome or R1 under the token.
 * Refusals change nothing and write no audit entry. Racing the worker or another trigger, exactly one owner
 * reconciles the attempt and its effect is applied once.
 */
class ManualReconciliationIT extends ReconciliationTestSupport {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PASSWORD = "admin-test-password";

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

    /** Before the deadline the provider's {@code SUCCEEDED} applies T4: order confirmed, stock sold once, audited. */
    @Test
    void beforeTheDeadlineAQueryAnsweredSucceededConfirmsTheOrder() {
        PendingOrder order = unknownOrder(2, false);
        providerDecides(order, Scenario.SUCCEED);

        HttpResponse<String> response = reconcile(order.attemptId());

        JsonNode body = okBody(response);
        assertThat(body.get("paymentAttemptId").asString()).isEqualTo(order.attemptId().toString());
        assertThat(body.get("outcome").asString()).isEqualTo("SUCCEEDED");
        assertThat(body.get("nextReconcileAt").isNull()).isTrue();
        assertThat(attempt(order.attemptId())).containsEntry("status", "SUCCEEDED").containsEntry("locked_by", null)
                .containsEntry("authorize_request_count", 1);
        assertThat(orderStatus(order.orderId())).isEqualTo("CONFIRMED");
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(8, 0));
        assertThat(paymentEvents(order.attemptId(), OutboxEventType.PAYMENT_SUCCEEDED)).isEqualTo(1);
        assertAuditEntry(order.attemptId(), response, false);
        invariantAssertions.assertAllStateInvariants();
    }

    /** The provider's {@code FAILED} applies T5 with its code: the stock is released. */
    @Test
    void aQueryAnsweredFailedFailsThePayment() {
        PendingOrder order = unknownOrder(2, false);
        providerDecides(order, Scenario.FAIL);

        JsonNode body = okBody(reconcile(order.attemptId()));

        assertThat(body.get("outcome").asString()).isEqualTo("FAILED");
        assertThat(body.get("nextReconcileAt").isNull()).isTrue();
        assertThat(attempt(order.attemptId())).containsEntry("status", "FAILED")
                .containsEntry("failure_code", "CARD_DECLINED").containsEntry("locked_by", null);
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(10, 0));
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * R-14 through the trigger (§6.6.1): before the deadline {@code NOT_FOUND} is not a decision; {@code authorize} is sent again with the
     * same ID, counted on the attempt and in {@code flashforge_payment_reauthorize_total}; the provider keeps one
     * record.
     */
    @Test
    void r14BeforeTheDeadlineNotFoundAuthorizesAgainWithTheSameId() {
        PendingOrder order = unknownOrder(1, false);
        double reauthorizesBefore = reauthorizeCount();

        JsonNode body = okBody(reconcile(order.attemptId()));

        assertThat(body.get("outcome").asString()).isEqualTo("SUCCEEDED");
        assertThat(attempt(order.attemptId())).containsEntry("status", "SUCCEEDED")
                .containsEntry("authorize_request_count", 2);
        assertThat(simulatedPayment(order.attemptId())).containsEntry("status", "SUCCEEDED")
                .containsEntry("authorize_calls", 1);
        assertThat(simulatedPayments()).isEqualTo(1);
        assertThat(reauthorizeCount()).isEqualTo(reauthorizesBefore + 1);
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(9, 0));
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * R-11: after the deadline (an overdue attempt) the trigger voids: {@code 200 VOIDED}, the stock released once,
     * the audit entry {@code PAYMENT_RECONCILE_TRIGGERED}.
     */
    @Test
    void r11AfterTheDeadlineTheAttemptIsVoidedAndAudited() {
        PendingOrder order = unknownOrder(2, true);
        assertThat(overdueCount()).isEqualTo(1);

        HttpResponse<String> response = reconcile(order.attemptId());

        assertThat(okBody(response).get("outcome").asString()).isEqualTo("VOIDED");
        assertThat(attempt(order.attemptId())).containsEntry("status", "VOIDED").containsEntry("locked_by", null)
                .containsEntry("authorize_request_count", 1);
        assertThat(simulatedPayment(order.attemptId())).containsEntry("status", "VOIDED");
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(10, 0));
        assertThat(overdueCount()).isZero();
        assertAuditEntry(order.attemptId(), response, true);
        invariantAssertions.assertAllStateInvariants();
    }

    /** After the deadline, a void the provider refuses as already succeeded applies T4, as for the worker. */
    @Test
    void aVoidAnsweredAlreadySucceededConfirmsTheOrder() {
        PendingOrder order = unknownOrder(1, true);
        providerDecides(order, Scenario.SUCCEED);

        assertThat(okBody(reconcile(order.attemptId())).get("outcome").asString()).isEqualTo("SUCCEEDED");

        assertThat(attemptStatus(order.attemptId())).isEqualTo("SUCCEEDED");
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(9, 0));
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * Without a definite answer ({@code HOLD}: the provider says {@code PENDING}) the attempt is rescheduled (R1):
     * {@code STILL_UNKNOWN} with the next check from the database, the lease released, the stock still reserved.
     */
    @Test
    void withoutADefiniteAnswerTheAttemptStaysUnknownAndIsRescheduled() {
        PendingOrder order = unknownOrder(2, false);
        providerDecides(order, Scenario.HOLD);

        JsonNode body = okBody(reconcile(order.attemptId()));

        assertThat(body.get("outcome").asString()).isEqualTo("STILL_UNKNOWN");
        Instant nextReconcileAt = Instant.parse(body.get("nextReconcileAt").asString());
        Map<String, Object> row = reconcileRow(order.attemptId());
        assertThat(row).containsEntry("status", "UNKNOWN").containsEntry("locked_by", null)
                .containsEntry("locked_until", null).containsEntry("reconcile_attempts", 1)
                .containsEntry("last_reconcile_error", "query answered PENDING");
        assertThat(nextReconcileAt).isEqualTo(nextReconcileAt(order.attemptId()));
        assertThat(jdbcClient.sql("SELECT next_reconcile_at > clock_timestamp() FROM payment_attempts WHERE id = :id")
                .param("id", order.attemptId()).query(Boolean.class).single()).isTrue();
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(10, 2));
        assertThat(auditEntries()).isEqualTo(1);
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * R-12: the worker holds the lease: {@code 409 RECONCILIATION_IN_PROGRESS}, nothing called, nothing written, the lease
     * untouched; the worker then reconciles as if nobody had asked.
     */
    @Test
    void r12ALeaseHeldByTheWorkerIsRefusedWithReconciliationInProgress() {
        PendingOrder order = unknownOrder(1, false);
        providerDecides(order, Scenario.SUCCEED);
        ClaimedAttempt workerClaim = claimAttempt(applicationReconciler);
        Map<String, Object> before = reconcileRow(order.attemptId());

        assertProblem(reconcile(order.attemptId()), 409, "RECONCILIATION_IN_PROGRESS");

        assertThat(reconcileRow(order.attemptId())).isEqualTo(before)
                .containsEntry("locked_by", workerClaim.leaseToken());
        assertThat(auditEntries()).isZero();
        assertThat(reconcile(applicationReconciler, workerClaim)).isEqualTo(ReconciliationResult.SUCCEEDED);
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(9, 0));
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * ADR-010 token rule: an expired lease of the worker is claimed by the trigger with a new token; the old owner's
     * late result changes nothing ({@code LEASE_LOST}) and the effect is applied once.
     */
    @Test
    void anExpiredWorkerLeaseIsTakenOverAndTheOldOwnerWritesNothing() {
        PendingOrder order = unknownOrder(1, false);
        providerDecides(order, Scenario.SUCCEED);
        ClaimedAttempt staleClaim = claimAttempt(applicationReconciler);
        expireAttemptLease(order.attemptId());
        double leaseLostBefore = reconciliationLeaseLostCount();

        assertThat(okBody(reconcile(order.attemptId())).get("outcome").asString()).isEqualTo("SUCCEEDED");
        assertThat(reconcile(applicationReconciler, staleClaim)).isEqualTo(ReconciliationResult.LEASE_LOST);

        assertThat(reconciliationLeaseLostCount()).isEqualTo(leaseLostBefore + 1);
        assertThat(paymentEvents(order.attemptId(), OutboxEventType.PAYMENT_SUCCEEDED)).isEqualTo(1);
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(9, 0));
        invariantAssertions.assertAllStateInvariants();
    }

    /** R-12: no such attempt → {@code 404 PAYMENT_NOT_FOUND}; a malformed ID → {@code 400}. */
    @Test
    void r12AnUnknownAttemptIsNotFoundAndAMalformedIdIsInvalid() {
        assertProblem(reconcile(UUID.randomUUID()), 404, "PAYMENT_NOT_FOUND");
        assertProblem(admin.post("/api/v1/admin/payments/not-a-uuid/reconcile", null), 400, "VALIDATION_FAILED");
        assertThat(auditEntries()).isZero();
    }

    /** R-12: a {@code PENDING} attempt (never decided) and a decided one are not reconcilable; nothing changes. */
    @Test
    void r12OnlyAnUnknownAttemptCanBeReconciled() {
        PendingOrder pending = pendingOrder(1);
        PendingOrder succeeded = pendingOrder(1);
        jdbcClient.sql("UPDATE outbox_events SET status = 'DEAD_LETTER', attempt_count = 11 WHERE id = :id")
                .param("id", pending.eventId()).update();
        runRound(applicationDispatcher);
        assertThat(attemptStatus(succeeded.attemptId())).isEqualTo("SUCCEEDED");
        Map<String, Object> pendingBefore = attempt(pending.attemptId());
        Map<String, Object> succeededBefore = attempt(succeeded.attemptId());

        assertProblem(reconcile(pending.attemptId()), 409, "PAYMENT_NOT_RECONCILABLE");
        assertProblem(reconcile(succeeded.attemptId()), 409, "PAYMENT_NOT_RECONCILABLE");

        assertThat(attempt(pending.attemptId())).isEqualTo(pendingBefore);
        assertThat(attempt(succeeded.attemptId())).isEqualTo(succeededBefore);
        assertThat(auditEntries()).isZero();
    }

    /** R-13: {@code ADMIN} role and the CSRF token are required; a refused request changes nothing. */
    @Test
    void r13TheTriggerNeedsAnAdminSessionAndTheCsrfToken() {
        PendingOrder order = unknownOrder(1, false);
        providerDecides(order, Scenario.SUCCEED);
        String path = path(order.attemptId());
        testData.createUser("customer@example.test", "CUSTOMER", PASSWORD);
        Map<String, Object> before = reconcileRow(order.attemptId());

        try (ApiClient customer = new ApiClient(port).login("customer@example.test", PASSWORD)) {
            assertProblem(customer.post(path, null), 403, "ACCESS_DENIED");
        }
        try (ApiClient anonymous = new ApiClient(port)) {
            anonymous.get("/api/v1/auth/csrf");
            assertProblem(anonymous.post(path, null), 401, "AUTHENTICATION_REQUIRED");
        }
        assertProblem(admin.postWithoutCsrf(path, ""), 403, "CSRF_TOKEN_INVALID");

        assertThat(reconcileRow(order.attemptId())).isEqualTo(before).containsEntry("locked_by", null);
        assertThat(auditEntries()).isZero();
    }

    /**
     * The trigger and a worker round start together on one due attempt the provider has not seen: exactly one of
     * them claims it (the other is refused or finds nothing due), and the effect — one {@code authorize} at the
     * provider, one T4, one event, the stock sold once — is applied once. Repeated, because the winner varies.
     */
    @RepeatedTest(20)
    void theTriggerRacingTheWorkerReconcilesTheAttemptOnce() throws Exception {
        PendingOrder order = unknownOrder(1, false);
        CyclicBarrier start = new CyclicBarrier(2);
        Future<Integer> workerClaims;
        Future<HttpResponse<String>> manual;
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            workerClaims = executor.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return runReconciliation(applicationReconciler);
            });
            manual = executor.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return reconcile(order.attemptId());
            });
        }
        HttpResponse<String> response = manual.get();
        int claimedByWorker = workerClaims.get();

        if (response.statusCode() == 200) {
            assertThat(JSON.readTree(response.body()).get("outcome").asString()).isEqualTo("SUCCEEDED");
            assertThat(claimedByWorker).isZero();
            assertThat(auditEntries()).isEqualTo(1);
        } else {
            assertThat(response.statusCode()).isEqualTo(409);
            assertThat(response.body()).containsAnyOf("\"code\":\"RECONCILIATION_IN_PROGRESS\"",
                    "\"code\":\"PAYMENT_NOT_RECONCILABLE\"");
            assertThat(claimedByWorker).isEqualTo(1);
            assertThat(auditEntries()).isZero();
        }
        assertReconciledOnce(order);
    }

    /** Two Admins trigger the same attempt at once: one reconciles it, the other is refused; one effect. */
    @RepeatedTest(5)
    void concurrentTriggersReconcileTheAttemptOnce() throws Exception {
        PendingOrder order = unknownOrder(1, false);
        testData.createUser("second-admin@example.test", "ADMIN", PASSWORD);
        List<Future<HttpResponse<String>>> responses = new ArrayList<>();
        try (ApiClient secondAdmin = new ApiClient(port).login("second-admin@example.test", PASSWORD);
                ExecutorService executor = Executors.newFixedThreadPool(2)) {
            CyclicBarrier start = new CyclicBarrier(2);
            for (ApiClient client : List.of(admin, secondAdmin)) {
                responses.add(executor.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return client.post(path(order.attemptId()), null);
                }));
            }
            int reconciled = 0;
            for (Future<HttpResponse<String>> response : responses) {
                HttpResponse<String> result = response.get();
                if (result.statusCode() == 200) {
                    reconciled++;
                } else {
                    assertThat(result.statusCode()).isEqualTo(409);
                    assertThat(result.body()).containsAnyOf("\"code\":\"RECONCILIATION_IN_PROGRESS\"",
                            "\"code\":\"PAYMENT_NOT_RECONCILABLE\"");
                }
            }
            assertThat(reconciled).isEqualTo(1);
        }
        assertThat(auditEntries()).isEqualTo(1);
        assertReconciledOnce(order);
    }

    /** One {@code authorize} after {@code NOT_FOUND}, by exactly one owner, and one T4. */
    private void assertReconciledOnce(PendingOrder order) {
        assertThat(attempt(order.attemptId())).containsEntry("status", "SUCCEEDED").containsEntry("locked_by", null)
                .containsEntry("authorize_request_count", 2);
        assertThat(simulatedPayment(order.attemptId())).containsEntry("status", "SUCCEEDED")
                .containsEntry("authorize_calls", 1);
        assertThat(paymentEvents(order.attemptId(), OutboxEventType.PAYMENT_SUCCEEDED)).isEqualTo(1);
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(9, 0));
        invariantAssertions.assertAllStateInvariants();
    }

    private void assertAuditEntry(UUID attemptId, HttpResponse<String> response, boolean deadlinePassed) {
        Map<String, Object> entry = jdbcClient.sql("""
                        SELECT actor_user_id, action, entity_type, entity_id, reason, correlation_id,
                               metadata ->> 'deadlinePassed' AS deadline_passed,
                               metadata ->> 'reconcileAttempts' AS reconcile_attempts
                          FROM audit_logs
                        """).query().singleRow();
        assertThat(entry).containsEntry("actor_user_id", adminId)
                .containsEntry("action", "PAYMENT_RECONCILE_TRIGGERED")
                .containsEntry("entity_type", "PAYMENT_ATTEMPT")
                .containsEntry("entity_id", attemptId)
                .containsEntry("reason", null)
                .containsEntry("deadline_passed", String.valueOf(deadlinePassed))
                .containsEntry("reconcile_attempts", "0")
                .containsEntry("correlation_id", response.headers().firstValue("X-Correlation-ID").orElseThrow());
    }

    private Instant nextReconcileAt(UUID attemptId) {
        return jdbcClient.sql("SELECT next_reconcile_at FROM payment_attempts WHERE id = :id").param("id", attemptId)
                .query(OffsetDateTime.class).single().toInstant();
    }

    private HttpResponse<String> reconcile(UUID attemptId) {
        return admin.post(path(attemptId), null);
    }

    private static String path(UUID attemptId) {
        return "/api/v1/admin/payments/" + attemptId + "/reconcile";
    }

    private long auditEntries() {
        return jdbcClient.sql("SELECT count(*) FROM audit_logs").query(Long.class).single();
    }

    private static JsonNode okBody(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.body()).contains("\"code\":\"" + code + "\"");
    }
}
