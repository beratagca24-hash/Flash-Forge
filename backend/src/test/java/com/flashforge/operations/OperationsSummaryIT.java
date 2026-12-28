package com.flashforge.operations;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.flashforge.payment.PaymentTestSupport;
import com.flashforge.paymentsimulator.PaymentSimulator.Scenario;
import com.flashforge.support.ApiClient;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code GET /admin/operations/summary} ({@code ApiSpecification.md} §5.6): the numbers of the Admin overview in one
 * request. They must equal the totals of the lists the overview links to.
 */
class OperationsSummaryIT extends PaymentTestSupport {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String ADMIN_API = "/api/v1/admin";
    private static final String PATH = ADMIN_API + "/operations/summary";
    private static final String PASSWORD = "admin-test-password";

    /** Each map of the response, and the list and filter that show its records. */
    private static final Map<String, String> LISTS = Map.of(
            "campaigns", "/campaigns?effectiveStatus=",
            "reservations", "/reservations?status=",
            "orders", "/orders?status=",
            "payments", "/payments?status=",
            "events", "/events?status=");

    @LocalServerPort
    private int port;

    @Autowired
    private DataSource dataSource;

    private ApiClient admin;

    @BeforeEach
    void logInAsAdmin() {
        testData.createUser("admin@example.test", "ADMIN", PASSWORD);
        admin = new ApiClient(port).login("admin@example.test", PASSWORD);
    }

    @AfterEach
    void closeClient() {
        admin.close();
    }

    @Test
    void everyStatusIsThereWithoutAnyRecord() {
        JsonNode summary = summary();

        assertThat(List.copyOf(summary.propertyNames())).containsExactly("generatedAt", "overduePayments", "products",
                "campaigns", "reservations", "orders", "payments", "events");
        assertCounts(summary, "products", Map.of("ACTIVE", 0, "INACTIVE", 0, "ARCHIVED", 0));
        assertCounts(summary, "campaigns", Map.of("DRAFT", 0, "SCHEDULED", 0, "ACTIVE", 0, "ENDED", 0));
        assertCounts(summary, "reservations",
                Map.of("ACTIVE", 0, "PAYMENT_PENDING", 0, "CONFIRMED", 0, "EXPIRED", 0, "RELEASED", 0));
        assertCounts(summary, "orders", Map.of("PENDING_PAYMENT", 0, "CONFIRMED", 0, "PAYMENT_FAILED", 0));
        assertCounts(summary, "payments",
                Map.of("PENDING", 0, "UNKNOWN", 0, "SUCCEEDED", 0, "FAILED", 0, "VOIDED", 0));
        assertCounts(summary, "events",
                Map.of("PENDING", 0, "PROCESSING", 0, "PROCESSED", 0, "RETRY_SCHEDULED", 0, "DEAD_LETTER", 0));
        assertThat(summary.get("overduePayments").asLong()).isZero();
        assertThat(Instant.parse(summary.get("generatedAt").asString())).isBefore(Instant.now().plusSeconds(60));
    }

    @Test
    void theNumbersEqualTheTotalsOfTheLists() {
        UUID product = testData.createProductWithStock(STOCK);
        UUID campaign = testData.createActiveCampaign(product, UNIT_PRICE);
        setStatus("products", testData.createProductWithStock(STOCK), "INACTIVE");
        setStatus("campaigns", testData.createActiveCampaign(product, UNIT_PRICE), "DRAFT");
        UUID over = testData.createActiveCampaign(product, UNIT_PRICE);
        jdbcClient.sql("UPDATE campaigns SET ends_at = clock_timestamp() - interval '1 minute' WHERE id = :id")
                .param("id", over).update();
        pendingOrder(product, campaign, 1, null);
        PendingOrder declined = pendingOrder(product, campaign, 1, null);
        simulator.overrideScenario(declined.attemptId(), Scenario.FAIL, "CARD_DECLINED");
        runRound(applicationDispatcher);
        pendingOrder(product, campaign, 1, null);
        activeReservation(testData.createUser(), product, campaign, 1);
        makeUnknown(pendingOrder(product, campaign, 1, null), "-1 minute");
        makeUnknown(pendingOrder(product, campaign, 1, null), "10 minutes");

        JsonNode summary = summary();

        assertCounts(summary, "products", Map.of("ACTIVE", 1, "INACTIVE", 1, "ARCHIVED", 0));
        assertCounts(summary, "campaigns", Map.of("DRAFT", 1, "SCHEDULED", 0, "ACTIVE", 1, "ENDED", 1));
        assertCounts(summary, "reservations",
                Map.of("ACTIVE", 1, "PAYMENT_PENDING", 3, "CONFIRMED", 1, "EXPIRED", 0, "RELEASED", 1));
        assertCounts(summary, "orders", Map.of("PENDING_PAYMENT", 3, "CONFIRMED", 1, "PAYMENT_FAILED", 1));
        assertCounts(summary, "payments",
                Map.of("PENDING", 1, "UNKNOWN", 2, "SUCCEEDED", 1, "FAILED", 1, "VOIDED", 0));
        assertThat(summary.get("overduePayments").asLong()).isEqualTo(1);
        assertThat(total(ADMIN_API + "/payments?overdue=true")).isEqualTo(1);
        LISTS.forEach((name, list) -> summary.get(name).propertyNames().forEach(status ->
                assertThat(summary.get(name).get(status).asLong()).as(name + " " + status)
                        .isEqualTo(total(ADMIN_API + list + status))));
        assertThat(summary.get("products").get("ACTIVE").asLong()).isEqualTo(total("/api/v1/products"));
        assertThat(summary.get("events").get("PROCESSED").asLong()).isPositive();
    }

    /**
     * The events are counted last. While that count waits, an event and a product are committed: the snapshot is
     * older, so neither may appear. With READ COMMITTED the event would be counted and the product would not.
     */
    @Test
    void allNumbersComeFromOneSnapshot() throws Exception {
        try (Connection holder = dataSource.getConnection(); Statement statement = holder.createStatement()) {
            holder.setAutoCommit(false);
            statement.execute("LOCK TABLE outbox_events IN ACCESS EXCLUSIVE MODE");

            CompletableFuture<JsonNode> summary = CompletableFuture.supplyAsync(this::summary);
            awaitOneSessionWaitingForALock();
            testData.createProductWithStock(STOCK);
            statement.execute("""
                    INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, schema_version, payload,
                                               status, attempt_count, processed_at)
                    VALUES (gen_random_uuid(), 'RESERVATION', gen_random_uuid(), 'ReservationCreated', 1, '{}'::jsonb,
                            'PROCESSED', 1, clock_timestamp())
                    """);
            holder.commit();

            JsonNode seen = summary.get(15, TimeUnit.SECONDS);
            assertThat(seen.get("products").get("ACTIVE").asLong()).isZero();
            assertThat(seen.get("events").get("PROCESSED").asLong()).isZero();
        }
        assertThat(summary().get("events").get("PROCESSED").asLong()).isEqualTo(1);
    }

    @Test
    void onlyAnAdminSeesTheSummary() {
        testData.createUser("customer@example.test", "CUSTOMER", PASSWORD);

        try (ApiClient customer = new ApiClient(port).login("customer@example.test", PASSWORD);
                ApiClient anonymous = new ApiClient(port)) {
            assertProblem(customer.get(PATH), 403, "ACCESS_DENIED");
            assertProblem(anonymous.get(PATH), 401, "AUTHENTICATION_REQUIRED");
        }
        assertProblem(admin.post(PATH, "{}"), 405, "METHOD_NOT_ALLOWED");
    }

    /** The HTTP pool's lock_timeout is 2 s, so the holder must commit soon after the request starts waiting. */
    private void awaitOneSessionWaitingForALock() throws InterruptedException {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(1));
        while (Instant.now().isBefore(deadline)) {
            long waiting = jdbcClient.sql("""
                            SELECT count(*) FROM pg_stat_activity
                             WHERE datname = current_database() AND wait_event_type = 'Lock'
                            """).query(Long.class).single();
            if (waiting == 1) {
                return;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("The summary did not wait for the events");
    }

    private JsonNode summary() {
        HttpResponse<String> response = admin.get(PATH);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private long total(String list) {
        HttpResponse<String> response = admin.get(list);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body()).get("totalElements").asLong();
    }

    /** As the payment worker leaves an attempt without an answer; the deadline is relative to the database clock. */
    private void makeUnknown(PendingOrder order, String deadline) {
        jdbcClient.sql("""
                        UPDATE payment_attempts
                           SET status = 'UNKNOWN', authorization_started_at = clock_timestamp(),
                               authorize_request_count = 1, next_reconcile_at = clock_timestamp(),
                               reconcile_deadline_at = clock_timestamp() + CAST(:deadline AS interval)
                         WHERE id = :id
                        """).param("deadline", deadline).param("id", order.attemptId()).update();
    }

    private void setStatus(String table, UUID id, String status) {
        jdbcClient.sql("UPDATE " + table + " SET status = :status WHERE id = :id").param("status", status)
                .param("id", id).update();
    }

    private static void assertCounts(JsonNode summary, String name, Map<String, Integer> expected) {
        JsonNode counts = summary.get(name);
        assertThat(counts.propertyNames()).as(name).containsExactlyInAnyOrderElementsOf(expected.keySet());
        expected.forEach((status, count) ->
                assertThat(counts.get(status).asInt()).as(name + " " + status).isEqualTo(count));
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(JSON.readTree(response.body()).get("code").asString()).isEqualTo(code);
    }
}
