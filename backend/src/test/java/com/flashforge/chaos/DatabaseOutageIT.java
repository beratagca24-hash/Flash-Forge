package com.flashforge.chaos;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.RepeatedTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;

import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.paymentsimulator.PaymentSimulator.Scenario;
import com.flashforge.support.ApiClient;
import com.flashforge.support.InvariantAssertions.StockSnapshot;
import com.flashforge.support.Repetitions;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The database goes away while the application works, and comes back (TEST-009, {@code TestingStrategy.md} §8),
 * against a real PostgreSQL. {@link com.flashforge.support.DatabaseChaos#startOutage()} stops the database accepting
 * connections and kills every session of the application's pools, as a PostgreSQL restart or failover does; a gate
 * trigger decides the exact statement a transaction is at when that happens. Requests fail with an API error and
 * leave nothing behind; worker rounds fail without effect; once the database is back the same requests and the next
 * rounds do the work exactly once, and a unit that lost its connection while holding a lease is taken over only
 * after the lease expired. Every invariant of {@code TestingStrategy.md} §3.1 holds throughout.
 *
 * <p>The connection timeouts are shortened (HTTP and worker pool 250 ms, the smallest value Hikari accepts, instead of 3 s / 5 s; the test profile's
 * HTTP value is 15 s), so that a request or round during the outage fails fast, and the HTTP pool has 5 connections
 * instead of 20, so that it refills quickly after each outage; neither the classification of the failures nor the
 * recovery depends on these values. Own Spring context, hence its own PostgreSQL container.
 */
@TestPropertySource(properties = {"flashforge.datasource.http.connection-timeout=250",
        "flashforge.datasource.http.maximum-pool-size=5", "flashforge.datasource.worker.connection-timeout=250"})
class DatabaseOutageIT extends ChaosTestSupport {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PATH = "/api/v1/reservations";
    private static final String EMAIL = "customer@example.test";
    private static final String PASSWORD = "customer-test-password";

    @LocalServerPort
    private int port;

    /**
     * An outage cuts a reservation off inside its transaction, at the outbox insert, after stock, quota,
     * reservation, item and idempotency record were written; PostgreSQL rolls all of it back. The request fails on
     * its lost connection, and since the database is still down when the answer is written (the session store is
     * unreachable too), the client gets {@code 503 SERVICE_BUSY} with {@code Retry-After}. A new request during the
     * outage gets the same answer, in the API error format, although its session cannot even be read. When the
     * database is back both keys work: one reservation each, no replay, the stock reserved once per reservation.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void requestsDuringAnOutageFailCleanlyAndTheSameKeysWorkOnceTheDatabaseIsBack() throws Exception {
        UUID customerId = testData.createUser(EMAIL, "CUSTOMER", PASSWORD);
        UUID productId = testData.createProductWithStock(STOCK);
        UUID campaignId = testData.createActiveCampaign(productId, UNIT_PRICE);
        String body = "{\"campaignId\":\"" + campaignId + "\",\"items\":[{\"productId\":\"" + productId
                + "\",\"quantity\":2}]}";
        try (ApiClient customer = new ApiClient(port).login(EMAIL, PASSWORD)) {
            chaosDb.installGate("outbox_events", "INSERT", "NEW.event_type = 'ReservationCreated'");
            CompletableFuture<HttpResponse<String>> cutOff = CompletableFuture.supplyAsync(
                    () -> customer.post(PATH, body, "Idempotency-Key", "key-cut-off"));
            int request = chaosDb.awaitGatedBackend();
            assertThat(chaosDb.tablesWrittenBy(request)).contains("inventory", "customer_campaign_quotas",
                    "reservations", "reservation_items", "idempotency_records", "outbox_events");

            databaseDown();

            assertServiceBusy(cutOff.get(30, TimeUnit.SECONDS));
            assertServiceBusy(customer.post(PATH, body, "Idempotency-Key", "key-during-outage"));
            assertNothingWritten(chaosDb.sql(), productId);

            databaseBack();
            chaosDb.removeGate();

            HttpResponse<String> retried = customer.post(PATH, body, "Idempotency-Key", "key-cut-off");
            HttpResponse<String> later = customer.post(PATH, body, "Idempotency-Key", "key-during-outage");
            assertThat(retried.statusCode()).as(retried.body()).isEqualTo(201);
            assertThat(retried.headers().firstValue("Idempotent-Replayed")).isEmpty();
            assertThat(later.statusCode()).as(later.body()).isEqualTo(201);
            assertThat(later.headers().firstValue("Idempotent-Replayed")).isEmpty();
        }
        assertThat(count("reservations")).isEqualTo(2);
        assertThat(count("idempotency_records")).isEqualTo(2);
        assertThat(stock(productId)).isEqualTo(new StockSnapshot(STOCK, 4));
        assertThat(invariantAssertions.quotaHeld(campaignId, productId, customerId)).isEqualTo(4);
        assertAllInvariants();
    }

    /**
     * Only the request's own connection is lost, inside its transaction at the outbox insert, while the database stays
     * up (a killed backend, a broken network path): PostgreSQL rolls the transaction back, the client gets
     * {@code 500 INTERNAL_ERROR} (a lost connection is not one of the "busy" failures of ADR-011 §5; nothing was
     * committed, so the same key may be sent again), the pool drops the dead connection, and the same key then makes
     * exactly one reservation.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void aRequestWhoseConnectionIsKilledMidTransactionLeavesNothingAndItsKeyWorksAgain() throws Exception {
        UUID customerId = testData.createUser(EMAIL, "CUSTOMER", PASSWORD);
        UUID productId = testData.createProductWithStock(STOCK);
        UUID campaignId = testData.createActiveCampaign(productId, UNIT_PRICE);
        String body = "{\"campaignId\":\"" + campaignId + "\",\"items\":[{\"productId\":\"" + productId
                + "\",\"quantity\":2}]}";
        try (ApiClient customer = new ApiClient(port).login(EMAIL, PASSWORD)) {
            chaosDb.installGate("outbox_events", "INSERT", "NEW.event_type = 'ReservationCreated'");
            CompletableFuture<HttpResponse<String>> cutOff = CompletableFuture.supplyAsync(
                    () -> customer.post(PATH, body, "Idempotency-Key", "key-killed"));
            int request = chaosDb.awaitGatedBackend();
            assertThat(chaosDb.tablesWrittenBy(request)).contains("inventory", "customer_campaign_quotas",
                    "reservations", "reservation_items", "idempotency_records", "outbox_events");

            chaosDb.terminate(request);

            HttpResponse<String> failed = cutOff.get(30, TimeUnit.SECONDS);
            assertThat(failed.statusCode()).as(failed.body()).isEqualTo(500);
            assertThat(JSON.readTree(failed.body()).get("code").asString()).isEqualTo("INTERNAL_ERROR");
            assertNothingWritten(jdbcClient, productId);
            chaosDb.removeGate();

            HttpResponse<String> retried = customer.post(PATH, body, "Idempotency-Key", "key-killed");
            assertThat(retried.statusCode()).as(retried.body()).isEqualTo(201);
            assertThat(retried.headers().firstValue("Idempotent-Replayed")).isEmpty();
        }
        assertThat(count("reservations")).isEqualTo(1);
        assertThat(stock(productId)).isEqualTo(new StockSnapshot(STOCK, 2));
        assertThat(invariantAssertions.quotaHeld(campaignId, productId, customerId)).isEqualTo(2);
        assertAllInvariants();
    }

    /**
     * During an outage every worker round fails without effect: the expiry worker, the outbox dispatcher, the
     * reconciliation and the stale PENDING recovery each stop their round (nothing claimed, nothing changed, the
     * expiry poll counted as a failure). When the database is back the next rounds do all the work, once: the due
     * reservation expires and releases its stock, the new order is paid, the {@code UNKNOWN} attempt gets the
     * provider's decision.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void workerRoundsFailDuringAnOutageAndTheNextRoundsLoseNothing() {
        DueReservation due = dueReservation(1);
        PendingOrder newOrder = pendingOrder(2);
        PendingOrder unknown = unknownOrder(3, false);
        providerDecides(unknown, Scenario.SUCCEED);
        double failedPollsBefore = expiryRuns("failure");

        databaseDown();
        assertThat(runExpiry()).isZero();
        assertThat(runRound(applicationDispatcher)).isZero();
        assertThat(runReconciliation(applicationReconciler)).isZero();
        assertThat(runStalePendingRecovery()).isZero();
        assertThat(expiryRuns("failure")).isEqualTo(failedPollsBefore + 1);
        JdbcClient sql = chaosDb.sql();
        assertThat(status(sql, "reservations", due.reservationId())).isEqualTo("ACTIVE");
        assertThat(status(sql, "outbox_events", newOrder.eventId())).isEqualTo("PENDING");
        assertThat(sql.sql("SELECT status, locked_by FROM payment_attempts WHERE id = :id")
                .param("id", unknown.attemptId()).query().singleRow())
                .containsEntry("status", "UNKNOWN").containsEntry("locked_by", null);
        databaseBack();

        assertThat(runReconciliation(applicationReconciler)).isEqualTo(1);
        assertThat(runExpiry()).isEqualTo(1);
        runRound(applicationDispatcher);

        assertThat(reservationStatus(due.reservationId())).isEqualTo("EXPIRED");
        assertThat(expiredEvents(due.reservationId())).isEqualTo(1);
        assertThat(stock(due.productId())).isEqualTo(new StockSnapshot(STOCK, 0));
        assertThat(attemptStatus(newOrder.attemptId())).isEqualTo("SUCCEEDED");
        assertThat(simulatedPayment(newOrder.attemptId())).containsEntry("authorize_calls", 1);
        assertThat(stock(newOrder.productId())).isEqualTo(new StockSnapshot(STOCK - 2, 0));
        assertThat(attemptStatus(unknown.attemptId())).isEqualTo("SUCCEEDED");
        assertThat(paymentEvents(unknown.attemptId(), OutboxEventType.PAYMENT_SUCCEEDED)).isEqualTo(1);
        assertThat(stock(unknown.productId())).isEqualTo(new StockSnapshot(STOCK - 3, 0));
        assertThat(eventStatus(newOrder.eventId())).isEqualTo("PROCESSED");
        assertAllInvariants();
    }

    /**
     * The database goes away right after {@code authorize} answered {@code SUCCEEDED}: the handler cannot write the
     * outcome and the dispatcher cannot record the failure, so the event keeps its lease. When the database is back
     * nobody takes it over until the lease expires; then the next claim runs D0 again, gets the recorded decision for
     * the same ID and applies T4 once.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void aDispatchThatLosesTheDatabaseAfterAuthorizeIsTakenOverAfterItsLeaseAndPaysOnce() {
        PendingOrder order = pendingOrder(2);
        HookedGateway gatewayThenOutage = new HookedGateway(gateway).afterAuthorize(this::databaseDown);

        assertThat(runRound(dispatcherWith(handlerWith(gatewayThenOutage)))).isEqualTo(1);

        JdbcClient sql = chaosDb.sql();
        assertThat(status(sql, "outbox_events", order.eventId())).isEqualTo("PROCESSING");
        assertThat(status(sql, "payment_attempts", order.attemptId())).isEqualTo("PENDING");
        databaseBack();
        assertThat(event(order.eventId())).containsEntry("status", "PROCESSING").containsEntry("attempt_count", 1);
        assertThat(attempt(order.attemptId())).containsEntry("authorize_request_count", 1);
        assertThat(simulatedPayment(order.attemptId())).containsEntry("status", "SUCCEEDED")
                .containsEntry("authorize_calls", 1);
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(STOCK, 2));
        assertAllInvariants();

        assertThat(runRound(applicationDispatcher)).as("no takeover while the lease lasts").isZero();
        expireLease(order.eventId());
        runRound(applicationDispatcher);

        assertThat(attempt(order.attemptId())).containsEntry("status", "SUCCEEDED")
                .containsEntry("authorize_request_count", 2);
        assertThat(paymentEvents(order.attemptId(), OutboxEventType.PAYMENT_SUCCEEDED)).isEqualTo(1);
        assertThat(event(order.eventId())).containsEntry("status", "PROCESSED").containsEntry("attempt_count", 2);
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(STOCK - 2, 0));
        assertThat(simulatedPayments()).isEqualTo(1);
        assertThat(simulatedPayment(order.attemptId())).containsEntry("authorize_calls", 2);
        assertAllInvariants();
    }

    /**
     * The database goes away right after reconciliation's {@code query} answered {@code SUCCEEDED}: neither T4 nor R1
     * can be written, so the attempt keeps the reconciler's lease. When the database is back nobody takes it over
     * until the lease expires; then the next round queries again and applies T4 once.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void aReconciliationThatLosesTheDatabaseAfterItsQueryIsTakenOverAfterItsLeaseAndAppliesTheOutcomeOnce() {
        PendingOrder order = unknownOrder(2, false);
        providerDecides(order, Scenario.SUCCEED);
        SpyGateway gatewayThenOutage = new SpyGateway(gateway).afterAnswer(this::databaseDown);

        assertThat(runReconciliation(reconcilerWith(gatewayThenOutage))).isEqualTo(1);

        assertThat(gatewayThenOutage.queries()).isEqualTo(1);
        assertThat(status(chaosDb.sql(), "payment_attempts", order.attemptId())).isEqualTo("UNKNOWN");
        databaseBack();
        assertThat(reconcileRow(order.attemptId())).containsEntry("status", "UNKNOWN")
                .containsEntry("reconcile_attempts", 0);
        assertThat(reconcileRow(order.attemptId()).get("locked_by")).isNotNull();
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(STOCK, 2));
        assertAllInvariants();

        assertThat(runReconciliation(applicationReconciler)).as("no takeover while the lease lasts").isZero();
        expireAttemptLease(order.attemptId());
        assertThat(runReconciliation(applicationReconciler)).isEqualTo(1);

        assertThat(attemptStatus(order.attemptId())).isEqualTo("SUCCEEDED");
        assertThat(orderStatus(order.orderId())).isEqualTo("CONFIRMED");
        assertThat(paymentEvents(order.attemptId(), OutboxEventType.PAYMENT_SUCCEEDED)).isEqualTo(1);
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(STOCK - 2, 0));
        assertThat(simulatedPayments()).isEqualTo(1);
        assertThat(simulatedPayment(order.attemptId())).containsEntry("authorize_calls", 1);
        assertAllInvariants();
    }

    /** ADR-011 §5: {@code 503 SERVICE_BUSY}, {@code Retry-After: 1}, in the API error format with the request's ID. */
    private static void assertServiceBusy(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(503);
        assertThat(response.headers().firstValue("Retry-After")).hasValue("1");
        assertThat(response.headers().firstValue("Content-Type")).hasValue("application/problem+json");
        JsonNode problem = JSON.readTree(response.body());
        assertThat(problem.get("code").asString()).isEqualTo("SERVICE_BUSY");
        assertThat(problem.get("correlationId").asString())
                .isEqualTo(response.headers().firstValue("X-Correlation-ID").orElseThrow());
    }

    /** Nothing of the cut-off requests was committed; during an outage, read on the chaos connection. */
    private static void assertNothingWritten(JdbcClient sql, UUID productId) {
        for (String table : new String[] {"reservations", "reservation_items", "idempotency_records",
                "outbox_events"}) {
            assertThat(sql.sql("SELECT count(*) FROM " + table).query(Long.class).single()).as(table).isZero();
        }
        assertThat(sql.sql("SELECT reserved_quantity FROM inventory WHERE product_id = :id").param("id", productId)
                .query(Long.class).single()).isZero();
        assertThat(sql.sql("SELECT coalesce(sum(held_quantity), 0) FROM customer_campaign_quotas")
                .query(Long.class).single()).isZero();
    }

    private static String status(JdbcClient sql, String table, UUID id) {
        return sql.sql("SELECT status FROM " + table + " WHERE id = :id").param("id", id).query(String.class)
                .single();
    }

    private long count(String table) {
        return jdbcClient.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }
}
