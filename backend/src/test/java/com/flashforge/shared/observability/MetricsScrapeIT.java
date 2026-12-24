package com.flashforge.shared.observability;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.flashforge.support.ApiClient;
import com.flashforge.support.PostgresIntegrationTest;

/**
 * OPS-003 (ADR-013): Prometheus scrapes {@code /actuator/prometheus} without a session, but only on the separate
 * scrape listener, which answers nothing else; on the application's port the endpoint needs an {@code ADMIN} session
 * like the rest of the actuator. The scrape shows the metrics the dashboard needs, from their real sources, with
 * low-cardinality tags only.
 */
class MetricsScrapeIT extends PostgresIntegrationTest {

    private static final String PASSWORD = "scrape-test-password";
    private static final HttpClient PLAIN = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Autowired
    private MetricsScrapeListener scrapeListener;

    private ApiClient customer;
    private UUID customerId;

    @BeforeEach
    void logInAsCustomer() {
        customerId = testData.createUser("customer@example.test", "CUSTOMER", PASSWORD);
        customer = new ApiClient(port).login("customer@example.test", PASSWORD);
    }

    @AfterEach
    void closeClient() {
        customer.close();
    }

    @Test
    void theScrapeListenerIsSeparateFromTheApplicationPort() {
        assertThat(scrapeListener.localPort()).isPositive().isNotEqualTo(port);
    }

    @Test
    void theScrapeListenerServesPrometheusWithoutASession() {
        HttpResponse<String> response = scrape("GET", MetricsScrapeListener.PROMETHEUS_PATH);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("text/plain"));
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
        String body = response.body();
        // The three pools of ADR-011, each under its own name: active, idle, pending, timeouts.
        for (String pool : List.of("flashforge-http", "flashforge-worker", "flashforge-simulator")) {
            for (String metric : List.of("hikaricp_connections_active", "hikaricp_connections_idle",
                    "hikaricp_connections_pending", "hikaricp_connections_timeout_total", "hikaricp_connections_max")) {
                assertThat(body).contains(metric + "{pool=\"" + pool + "\"}");
            }
        }
        assertThat(body).contains(
                // Architecture.md §13 (OPS-002), now scraped.
                "flashforge_outbox_oldest_pending_age_seconds", "flashforge_outbox_dead_letter_total",
                "flashforge_worker_lease_lost_total{worker=\"outbox\"}",
                "flashforge_worker_lease_lost_total{worker=\"reconciliation\"}",
                "flashforge_payment_reconciliation_overdue ", "flashforge_payment_reconciliation_overdue_oldest_age_seconds",
                "flashforge_http_service_busy_total", "flashforge_reservation_expired_total",
                // OPS-003: expiry worker polls.
                "flashforge_reservation_expiry_runs_total{result=\"success\"}",
                "flashforge_reservation_expiry_runs_total{result=\"failure\"}",
                // Spring Boot's own meters.
                "jvm_memory_used_bytes", "jvm_gc_", "jvm_threads_live_threads", "process_cpu_usage");
    }

    /** Everything but {@code GET /actuator/prometheus} is "not found" on the listener: no API, no session, no health. */
    @ParameterizedTest
    @ValueSource(strings = {"/actuator", "/actuator/health", "/actuator/metrics", "/actuator/env",
            "/actuator/prometheus/", "/api/v1/products", "/api/v1/auth/csrf", "/"})
    void theScrapeListenerAnswersNothingElse(String path) {
        HttpResponse<String> response = scrape("GET", path);

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).isEmpty();
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
    }

    @Test
    void theScrapeListenerAcceptsOnlyGet() {
        assertThat(scrape("POST", MetricsScrapeListener.PROMETHEUS_PATH).statusCode()).isEqualTo(404);
        assertThat(scrape("DELETE", MetricsScrapeListener.PROMETHEUS_PATH).statusCode()).isEqualTo(404);
    }

    /** On the application's port the rules of OPS-002 are unchanged: anonymous 401, customer 403, Admin 200. */
    @Test
    void onTheApplicationPortPrometheusNeedsAnAdminSession() {
        try (ApiClient anonymous = new ApiClient(port)) {
            HttpResponse<String> response = anonymous.get(MetricsScrapeListener.PROMETHEUS_PATH);
            assertThat(response.statusCode()).isEqualTo(401);
            assertThat(response.body()).contains("\"code\":\"AUTHENTICATION_REQUIRED\"");
        }
        HttpResponse<String> asCustomer = customer.get(MetricsScrapeListener.PROMETHEUS_PATH);
        assertThat(asCustomer.statusCode()).isEqualTo(403);
        assertThat(asCustomer.body()).contains("\"code\":\"ACCESS_DENIED\"");

        testData.createUser("admin@example.test", "ADMIN", PASSWORD);
        try (ApiClient admin = new ApiClient(port).login("admin@example.test", PASSWORD)) {
            HttpResponse<String> response = admin.get(MetricsScrapeListener.PROMETHEUS_PATH);
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).contains("hikaricp_connections_active{pool=\"flashforge-http\"}");
        }
        // Health stays public on the application's port.
        try (ApiClient anonymous = new ApiClient(port)) {
            assertThat(anonymous.get("/actuator/health").statusCode()).isEqualTo(200);
        }
    }

    /**
     * Reservation outcomes and inventory results move with real requests, request latency has histogram buckets for
     * the percentiles, and no tag carries an ID.
     */
    @Test
    void reservationOutcomesAndRequestLatencyAreScraped() {
        UUID product = testData.createProductWithStock(3);
        UUID campaign = testData.createActiveCampaign(product, new BigDecimal("49.90"));
        testData.setCustomerLimit(campaign, product, 3);
        String before = scrapeBody();

        HttpResponse<String> created = customer.post("/api/v1/reservations", body(campaign, product, 2),
                "Idempotency-Key", "scrape-created");
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        assertThat(customer.post("/api/v1/reservations", body(campaign, product, 2), "Idempotency-Key",
                "scrape-created").statusCode()).isEqualTo(201);
        assertThat(customer.post("/api/v1/reservations", body(campaign, product, 2), "Idempotency-Key",
                "scrape-limit").statusCode()).isEqualTo(409);
        UUID scarce = testData.createProductWithStock(1);
        UUID scarceCampaign = testData.createActiveCampaign(scarce, new BigDecimal("9.90"));
        assertThat(customer.post("/api/v1/reservations", body(scarceCampaign, scarce, 2), "Idempotency-Key",
                "scrape-stock").statusCode()).isEqualTo(409);
        assertThat(customer.post("/api/v1/reservations", body(UUID.randomUUID(), product, 1), "Idempotency-Key",
                "scrape-unknown").statusCode()).isEqualTo(404);

        String after = scrapeBody();
        String reservations = "flashforge_reservation_create_seconds_count";
        assertThat(delta(before, after, reservations, "outcome=\"created\"", "error=\"none\"")).isEqualTo(1);
        assertThat(delta(before, after, reservations, "outcome=\"replayed\"")).isEqualTo(1);
        assertThat(delta(before, after, reservations, "outcome=\"limit_exceeded\"")).isEqualTo(1);
        assertThat(delta(before, after, reservations, "outcome=\"insufficient_stock\"", "error=\"none\"")).isEqualTo(1);
        assertThat(delta(before, after, reservations, "outcome=\"refused\"")).isEqualTo(1);
        String inventory = "flashforge_inventory_reserve_seconds_count";
        assertThat(delta(before, after, inventory, "outcome=\"reserved\"")).isEqualTo(1);
        assertThat(delta(before, after, inventory, "outcome=\"insufficient_stock\"")).isEqualTo(1);

        // Latency: fixed buckets per URI template; no IDs anywhere in the scrape.
        assertThat(after).contains("http_server_requests_seconds_bucket{").contains("le=\"0.1\"")
                .contains("uri=\"/api/v1/reservations\"");
        String reservationId = created.body().replaceAll(".*\"reservationId\":\"([^\"]+)\".*", "$1");
        assertThat(after).doesNotContain(reservationId, customerId.toString(), product.toString(), campaign.toString());
        // Actuator requests are not observed: scrapes do not count as traffic.
        assertThat(after.lines().filter(line -> line.startsWith("http_server_requests_seconds_count")))
                .noneMatch(line -> line.contains("uri=\"/actuator"));
    }

    private String scrapeBody() {
        HttpResponse<String> response = scrape("GET", MetricsScrapeListener.PROMETHEUS_PATH);
        assertThat(response.statusCode()).isEqualTo(200);
        return response.body();
    }

    private HttpResponse<String> scrape(String method, String path) {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + scrapeListener.localPort() + path))
                .timeout(Duration.ofSeconds(10))
                .method(method, HttpRequest.BodyPublishers.noBody())
                .build();
        try {
            return PLAIN.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (java.io.IOException failure) {
            throw new IllegalStateException(failure);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    /** How much the sum of the series of {@code metric} that carry every label grew between the two scrapes. */
    private static double delta(String before, String after, String metric, String... labels) {
        return sum(after, metric, labels) - sum(before, metric, labels);
    }

    private static double sum(String scrape, String metric, String... labels) {
        return scrape.lines()
                .filter(line -> line.startsWith(metric + "{"))
                .filter(line -> Arrays.stream(labels).allMatch(line::contains))
                .mapToDouble(line -> Double.parseDouble(line.substring(line.lastIndexOf('}') + 1).trim().split(" ")[0]))
                .sum();
    }

    private static String body(UUID campaign, UUID product, int quantity) {
        return "{\"campaignId\":\"" + campaign + "\",\"items\":[{\"productId\":\"" + product + "\",\"quantity\":"
                + quantity + "}]}";
    }
}
