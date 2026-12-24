package com.flashforge.operations;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import com.flashforge.outbox.application.OutboxGauges;
import com.flashforge.reservation.application.ReservationExpiryWorker;
import com.flashforge.shared.metrics.GaugeRefreshWorker;
import com.flashforge.support.ApiClient;
import com.flashforge.support.PostgresIntegrationTest;
import com.flashforge.support.WorkerThread;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * OPS-002 ({@code Architecture.md} §13): the metrics are safely reachable. Health stays public and minimal; every
 * other actuator path, {@code /actuator/metrics} included, needs an {@code ADMIN} session (anonymous {@code 401},
 * customer {@code 403}); endpoints that are not exposed are {@code 404} even for an Admin. Every metric of §13 that
 * has a source is listed from startup, and its value moves when its event happens; the database-backed gauges are
 * read from memory, refreshed by the gauge refresh worker.
 */
class OperationalMetricsIT extends PostgresIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PASSWORD = "metrics-test-password";

    /** The Micrometer names of the §13 metrics (Prometheus adds {@code _total} to counters and {@code _} for dots). */
    private static final List<String> REQUIRED_METRICS = List.of(
            "flashforge.payment.reconciliation.overdue",
            "flashforge.payment.reconciliation.overdue.oldest.age.seconds",
            "flashforge.payment.stale.pending.recovered",
            "flashforge.outbox.oldest.pending.age.seconds",
            "flashforge.payment.not.dispatched.oldest.age.seconds",
            "flashforge.payment.reauthorize",
            "flashforge.outbox.dead.letter",
            "flashforge.worker.lease.lost",
            "flashforge.db.transient.retry",
            "flashforge.http.service.busy",
            "flashforge.reservation.expired");

    @LocalServerPort
    private int port;

    @Autowired
    private GaugeRefreshWorker gaugeRefreshWorker;

    @Autowired
    private OutboxGauges outboxGauges;

    @Autowired
    private ReservationExpiryWorker reservationExpiryWorker;

    @Autowired
    @Qualifier("workerTaskScheduler")
    private ThreadPoolTaskScheduler workerTaskScheduler;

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
    void anAdminReadsEveryRequiredMetric() {
        JsonNode names = ok(admin.get("/actuator/metrics")).get("names");
        List<String> listed = new ArrayList<>();
        names.forEach(name -> listed.add(name.asString()));

        assertThat(listed).containsAll(REQUIRED_METRICS);
        for (String metric : REQUIRED_METRICS) {
            JsonNode body = ok(admin.get("/actuator/metrics/" + metric));
            assertThat(body.get("name").asString()).isEqualTo(metric);
            assertThat(body.get("measurements")).isNotEmpty();
        }
        JsonNode retries = ok(admin.get("/actuator/metrics/flashforge.db.transient.retry"));
        List<String> sqlStates = new ArrayList<>();
        retries.get("availableTags").forEach(tag -> {
            if (tag.get("tag").asString().equals("sqlstate")) {
                tag.get("values").forEach(value -> sqlStates.add(value.asString()));
            }
        });
        assertThat(sqlStates).contains("40P01", "40001", "55P03");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator", "/actuator/metrics", "/actuator/metrics/flashforge.outbox.dead.letter",
            "/actuator/env", "/actuator/beans", "/actuator/heapdump", "/actuator/prometheus"})
    void anonymousCallersReachNothingButHealth(String path) {
        try (ApiClient anonymous = new ApiClient(port)) {
            assertProblem(anonymous.get(path), 401, "AUTHENTICATION_REQUIRED");
        }
    }

    @Test
    void aCustomerCannotReadTheMetrics() {
        testData.createUser("customer@example.test", "CUSTOMER", PASSWORD);
        try (ApiClient customer = new ApiClient(port).login("customer@example.test", PASSWORD)) {
            assertProblem(customer.get("/actuator/metrics"), 403, "ACCESS_DENIED");
            assertProblem(customer.get("/actuator/metrics/flashforge.http.service.busy"), 403, "ACCESS_DENIED");
        }
    }

    /**
     * Only health, metrics and prometheus (OPS-003, {@code MetricsScrapeIT}) are exposed: everything else is "not
     * found", also for an Admin.
     */
    @ParameterizedTest
    @ValueSource(strings = {"env", "configprops", "beans", "info", "loggers", "heapdump", "threaddump"})
    void otherEndpointsAreNotExposedEvenForAnAdmin(String endpoint) {
        assertThat(admin.get("/actuator/" + endpoint).statusCode()).isEqualTo(404);
    }

    /** Health stays public and shows no components or details, for anybody. */
    @Test
    void healthIsPublicAndMinimal() {
        try (ApiClient anonymous = new ApiClient(port)) {
            HttpResponse<String> response = anonymous.get("/actuator/health");
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).contains("\"status\":\"UP\"").doesNotContain("\"components\"", "\"details\"");
        }
        assertThat(admin.get("/actuator/health").body()).doesNotContain("\"components\"", "\"details\"");
    }

    /**
     * {@code flashforge_outbox_oldest_pending_age_seconds}: the longest an event has been due and waiting, from
     * {@code next_attempt_at}; events not due yet, processed or dead-lettered do not count. Read through the API.
     */
    @Test
    void theOutboxAgeGaugeShowsHowLongTheOldestDueEventWaited() {
        UUID waiting = insertEvent("PENDING", "clock_timestamp() - interval '5 minutes'");
        insertEvent("RETRY_SCHEDULED", "clock_timestamp() - interval '2 minutes'");
        insertEvent("RETRY_SCHEDULED", "clock_timestamp() + interval '10 minutes'");
        insertEvent("PROCESSED", "clock_timestamp() - interval '1 hour'");
        insertEvent("DEAD_LETTER", "clock_timestamp() - interval '1 hour'");

        refreshGauges();

        assertThat(metricValue("flashforge.outbox.oldest.pending.age.seconds")).isBetween(300.0, 360.0);
        assertThat(outboxGauges.oldestPendingAgeSeconds()).isBetween(300.0, 360.0);

        jdbcClient.sql("UPDATE outbox_events SET status = 'PROCESSED', processed_at = clock_timestamp() WHERE id = :id")
                .param("id", waiting).update();
        refreshGauges();

        assertThat(metricValue("flashforge.outbox.oldest.pending.age.seconds")).isBetween(120.0, 180.0);

        jdbcClient.sql("UPDATE outbox_events SET status = 'PROCESSED', processed_at = clock_timestamp()"
                + " WHERE status = 'RETRY_SCHEDULED'").update();
        refreshGauges();

        assertThat(metricValue("flashforge.outbox.oldest.pending.age.seconds")).isZero();
    }

    /** {@code flashforge_reservation_expired_total} counts each committed expiry, read through the API. */
    @Test
    void theExpiredReservationCounterMovesWithAnExpiry() {
        double before = metricValue("flashforge.reservation.expired");
        UUID customerId = testData.createUser();
        UUID productId = testData.createProductWithStock(5, 2);
        UUID campaignId = testData.createActiveCampaign(productId, new BigDecimal("99.90"));
        UUID reservationId = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO reservations (id, customer_id, campaign_id, status, expires_at)
                        VALUES (:id, :customerId, :campaignId, 'ACTIVE', clock_timestamp() - interval '1 second')
                        """)
                .param("id", reservationId).param("customerId", customerId).param("campaignId", campaignId).update();
        jdbcClient.sql("""
                        INSERT INTO reservation_items (id, reservation_id, product_id, quantity, unit_price, currency)
                        VALUES (gen_random_uuid(), :id, :productId, 2, 99.90, 'TRY')
                        """)
                .param("id", reservationId).param("productId", productId).update();
        testData.holdQuota(campaignId, productId, customerId, 2);

        assertThat(WorkerThread.call(workerTaskScheduler, reservationExpiryWorker::runOnce)).isEqualTo(1);

        assertThat(metricValue("flashforge.reservation.expired")).isEqualTo(before + 1);
        assertThat(WorkerThread.call(workerTaskScheduler, reservationExpiryWorker::runOnce)).isZero();
        assertThat(metricValue("flashforge.reservation.expired")).isEqualTo(before + 1);
    }

    private UUID insertEvent(String status, String nextAttemptAt) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, schema_version, payload,
                                                   status, attempt_count, next_attempt_at, processed_at)
                        VALUES (:id, 'RESERVATION', gen_random_uuid(), 'ReservationCreated', 1, '{}'::jsonb, :status,
                                CASE WHEN :status = 'PENDING' THEN 0 ELSE 3 END, %s,
                                CASE WHEN :status = 'PROCESSED' THEN clock_timestamp() END)
                        """.formatted(nextAttemptAt))
                .param("id", id).param("status", status).update();
        return id;
    }

    private void refreshGauges() {
        assertThat(WorkerThread.call(workerTaskScheduler, gaugeRefreshWorker::runOnce)).isPositive();
    }

    /** The metric's single value ({@code VALUE} for a gauge, {@code COUNT} for a counter) from the endpoint. */
    private double metricValue(String metric) {
        JsonNode measurements = ok(admin.get("/actuator/metrics/" + metric)).get("measurements");
        assertThat(measurements).hasSize(1);
        return measurements.get(0).get("value").asDouble();
    }

    private static JsonNode ok(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type"))
                .hasValueSatisfying(type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(response.body()).contains("\"code\":\"" + code + "\"", "\"correlationId\":\"");
    }
}
