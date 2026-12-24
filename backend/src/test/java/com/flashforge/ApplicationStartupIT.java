package com.flashforge;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.flashforge.support.PostgresIntegrationTest;

/**
 * BE-001 / DB-002: the application starts against a clean PostgreSQL, Flyway applies the migrations into
 * the {@code flashforge} schema, and the health endpoint reports UP.
 */
class ApplicationStartupIT extends PostgresIntegrationTest {

    @LocalServerPort
    private int port;

    @Test
    void flywayAppliedAllMigrationsSuccessfullyIntoTheFlashforgeSchema() {
        List<String> appliedVersions = jdbcClient.sql("""
                        SELECT version
                          FROM flashforge.flyway_schema_history
                         WHERE success AND version IS NOT NULL
                         ORDER BY installed_rank
                        """)
                .query(String.class)
                .list();
        long failedMigrations = jdbcClient.sql("SELECT count(*) FROM flashforge.flyway_schema_history WHERE NOT success")
                .query(Long.class)
                .single();

        assertThat(appliedVersions).containsExactly("2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13",
                "14", "15", "16", "17");
        assertThat(failedMigrations).isZero();
    }

    @Test
    void coreTablesExistInTheFlashforgeSchema() {
        List<String> tables = jdbcClient.sql("""
                        SELECT table_name
                          FROM information_schema.tables
                         WHERE table_schema = 'flashforge' AND table_name <> 'flyway_schema_history'
                         ORDER BY table_name
                        """)
                .query(String.class)
                .list();

        assertThat(tables).containsExactly("audit_logs", "campaign_products", "campaigns", "customer_campaign_quotas",
                "idempotency_records", "inventory",
                "order_items", "orders", "outbox_events", "payment_attempts", "products", "reservation_items", "reservations",
                "spring_session", "spring_session_attributes", "users");
    }

    @Test
    void healthEndpointReportsUp() throws Exception {
        HttpResponse<String> response = get("/actuator/health");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"status\":\"UP\"").doesNotContain("\"components\"", "\"details\"");
    }

    /**
     * Only health is public; metrics (OPS-002) needs an Admin session, and an anonymous caller cannot even tell which
     * other endpoints exist. What an Admin sees is in {@code OperationalMetricsIT}.
     */
    @ParameterizedTest
    @ValueSource(strings = {"env", "configprops", "beans", "metrics", "info", "loggers", "heapdump"})
    void otherActuatorEndpointsAreClosedToAnonymousCallers(String endpoint) throws Exception {
        assertThat(get("/actuator/" + endpoint).statusCode()).isEqualTo(401);
    }

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10))
                .GET()
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }
}
