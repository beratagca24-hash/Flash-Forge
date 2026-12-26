package com.flashforge.campaign;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.flashforge.support.ApiClient;
import com.flashforge.support.PostgresIntegrationTest;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** CAM-001: the campaign lifecycle through the admin API, logged in for real. */
class AdminCampaignIT extends PostgresIntegrationTest {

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

    @Test
    void createsADraft() {
        HttpResponse<String> response = create("Winter sale", hoursFromNow(-1), hoursFromNow(5));

        assertThat(response.statusCode()).isEqualTo(201);
        JsonNode body = JSON.readTree(response.body());
        assertThat(response.headers().firstValue("Location"))
                .hasValue("/api/v1/admin/campaigns/" + body.get("id").asString());
        assertThat(body.get("name").asString()).isEqualTo("Winter sale");
        assertThat(body.get("status").asString()).isEqualTo("DRAFT");
        assertThat(body.get("effectiveStatus").asString()).isEqualTo("DRAFT");

        HttpResponse<String> located = admin.get(response.headers().firstValue("Location").orElseThrow());
        assertThat(located.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(located.body())).isEqualTo(body);
    }

    @Test
    void readsACampaignInEveryStatus() {
        UUID id = createdId(hoursFromNow(-1), hoursFromNow(5));
        assertThat(field(admin.get("/api/v1/admin/campaigns/" + id), "status")).isEqualTo("DRAFT");

        addProduct(id);
        assertThat(admin.post("/api/v1/admin/campaigns/" + id + "/publish", "").statusCode()).isEqualTo(200);
        HttpResponse<String> published = admin.get("/api/v1/admin/campaigns/" + id);
        assertThat(field(published, "status")).isEqualTo("PUBLISHED");
        assertThat(field(published, "effectiveStatus")).isEqualTo("ACTIVE");

        assertThat(admin.post("/api/v1/admin/campaigns/" + id + "/end", "").statusCode()).isEqualTo(200);
        assertThat(field(admin.get("/api/v1/admin/campaigns/" + id), "status")).isEqualTo("ENDED");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"name\":\"S\",\"startsAt\":\"2026-12-24T10:00:00Z\",\"endsAt\":\"2026-12-24T10:00:00Z\"}",
            "{\"name\":\"S\",\"startsAt\":\"2026-12-24T10:00:00Z\",\"endsAt\":\"2026-12-24T09:00:00Z\"}",
            "{\"name\":\" \",\"startsAt\":\"2026-12-24T10:00:00Z\",\"endsAt\":\"2026-12-24T11:00:00Z\"}",
            "{\"name\":\"S\",\"endsAt\":\"2026-12-24T11:00:00Z\"}",
            "{\"name\":\"S\",\"startsAt\":\"tomorrow\",\"endsAt\":\"2026-12-24T11:00:00Z\"}"})
    void rejectsInvalidInput(String json) {
        assertProblem(admin.post("/api/v1/admin/campaigns", json), 400, "VALIDATION_FAILED");
        assertThat(count("campaigns")).isZero();
    }

    @Test
    void onlyADraftCanBeEdited() {
        UUID id = createdId(hoursFromNow(-1), hoursFromNow(5));

        HttpResponse<String> edited = admin.patch("/api/v1/admin/campaigns/" + id, "{\"name\":\"Renamed\"}");
        assertThat(edited.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(edited.body()).get("name").asString()).isEqualTo("Renamed");
        assertThat(jdbcClient.sql("SELECT updated_at > created_at FROM campaigns WHERE id = :id")
                .param("id", id).query(Boolean.class).single()).isTrue();

        addProduct(id);
        assertThat(admin.post("/api/v1/admin/campaigns/" + id + "/publish", "").statusCode()).isEqualTo(200);
        assertProblem(admin.patch("/api/v1/admin/campaigns/" + id, "{\"name\":\"Again\"}"), 409,
                "CAMPAIGN_INVALID_TRANSITION");
        assertThat(jdbcClient.sql("SELECT name FROM campaigns WHERE id = :id").param("id", id)
                .query(String.class).single()).isEqualTo("Renamed");
    }

    @Test
    void publishingNeedsAtLeastOneProduct() {
        UUID id = createdId(hoursFromNow(-1), hoursFromNow(5));

        assertProblem(admin.post("/api/v1/admin/campaigns/" + id + "/publish", ""), 409,
                "CAMPAIGN_INVALID_TRANSITION");
        assertThat(status(id)).isEqualTo("DRAFT");
    }

    /** The effective status comes from the database clock and the time range. */
    @Test
    void aPublishedCampaignIsScheduledActiveOrEndedByTime() {
        assertThat(publishedEffectiveStatus(hoursFromNow(1), hoursFromNow(5))).isEqualTo("SCHEDULED");
        assertThat(publishedEffectiveStatus(hoursFromNow(-1), hoursFromNow(5))).isEqualTo("ACTIVE");
        assertThat(publishedEffectiveStatus(hoursFromNow(-5), hoursFromNow(-1))).isEqualTo("ENDED");
    }

    @Test
    void endingWritesTheAuditEntryInTheSameTransaction() {
        UUID id = createdId(hoursFromNow(-1), hoursFromNow(5));
        addProduct(id);
        admin.post("/api/v1/admin/campaigns/" + id + "/publish", "");

        HttpResponse<String> response = admin.post("/api/v1/admin/campaigns/" + id + "/end", "");

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = JSON.readTree(response.body());
        assertThat(body.get("status").asString()).isEqualTo("ENDED");
        assertThat(body.get("effectiveStatus").asString()).isEqualTo("ENDED");
        Map<String, Object> entry = jdbcClient.sql("""
                        SELECT actor_user_id, action, entity_type, entity_id,
                               metadata ->> 'previousStatus' AS previous_status, correlation_id
                          FROM audit_logs
                        """).query().singleRow();
        assertThat(entry).containsEntry("actor_user_id", adminId)
                .containsEntry("action", "CAMPAIGN_ENDED")
                .containsEntry("entity_type", "CAMPAIGN")
                .containsEntry("entity_id", id)
                .containsEntry("previous_status", "PUBLISHED")
                .containsEntry("correlation_id", response.headers().firstValue("X-Correlation-ID").orElseThrow());
    }

    @Test
    void aDraftCanBeEndedButAnEndedCampaignCannotChange() {
        UUID id = createdId(hoursFromNow(-1), hoursFromNow(5));
        addProduct(id);

        assertThat(admin.post("/api/v1/admin/campaigns/" + id + "/end", "").statusCode()).isEqualTo(200);
        assertProblem(admin.post("/api/v1/admin/campaigns/" + id + "/end", ""), 409, "CAMPAIGN_INVALID_TRANSITION");
        assertProblem(admin.post("/api/v1/admin/campaigns/" + id + "/publish", ""), 409,
                "CAMPAIGN_INVALID_TRANSITION");
        assertThat(status(id)).isEqualTo("ENDED");
        assertThat(count("audit_logs")).isEqualTo(1);
    }

    @Test
    void aFailedAuditWriteLeavesTheCampaignAsItWas() {
        UUID id = createdId(hoursFromNow(-1), hoursFromNow(5));
        jdbcClient.sql("""
                CREATE FUNCTION fail_audit_insert() RETURNS trigger LANGUAGE plpgsql
                AS $$ BEGIN RAISE EXCEPTION 'forced audit failure'; END; $$
                """).update();
        jdbcClient.sql("""
                CREATE TRIGGER fail_audit_insert BEFORE INSERT ON audit_logs
                FOR EACH ROW EXECUTE FUNCTION fail_audit_insert()
                """).update();
        try {
            assertProblem(admin.post("/api/v1/admin/campaigns/" + id + "/end", ""), 500, "INTERNAL_ERROR");
        } finally {
            jdbcClient.sql("DROP TRIGGER fail_audit_insert ON audit_logs").update();
            jdbcClient.sql("DROP FUNCTION fail_audit_insert()").update();
        }

        assertThat(status(id)).isEqualTo("DRAFT");
    }

    @Test
    void anUnknownCampaignIsNotFound() {
        assertProblem(admin.post("/api/v1/admin/campaigns/" + UUID.randomUUID() + "/end", ""), 404,
                "CAMPAIGN_NOT_FOUND");
        assertProblem(admin.patch("/api/v1/admin/campaigns/" + UUID.randomUUID(), "{\"name\":\"X\"}"), 404,
                "CAMPAIGN_NOT_FOUND");
        assertProblem(admin.get("/api/v1/admin/campaigns/" + UUID.randomUUID()), 404, "CAMPAIGN_NOT_FOUND");
    }

    @Test
    void readingNeedsTheAdminRole() {
        UUID id = createdId(hoursFromNow(1), hoursFromNow(2));
        testData.createUser("customer@example.test", "CUSTOMER", PASSWORD);

        try (ApiClient customer = new ApiClient(port).login("customer@example.test", PASSWORD)) {
            assertProblem(customer.get("/api/v1/admin/campaigns/" + id), 403, "ACCESS_DENIED");
        }
        try (ApiClient anonymous = new ApiClient(port)) {
            assertProblem(anonymous.get("/api/v1/admin/campaigns/" + id), 401, "AUTHENTICATION_REQUIRED");
        }
    }

    @Test
    void writesNeedTheAdminRole() {
        String json = campaignJson("Sale", hoursFromNow(1), hoursFromNow(2));
        testData.createUser("customer@example.test", "CUSTOMER", PASSWORD);

        try (ApiClient customer = new ApiClient(port).login("customer@example.test", PASSWORD)) {
            assertProblem(customer.post("/api/v1/admin/campaigns", json), 403, "ACCESS_DENIED");
        }
        assertThat(count("campaigns")).isZero();
    }

    @Test
    void writesNeedTheCsrfToken() {
        String json = campaignJson("Sale", hoursFromNow(1), hoursFromNow(2));

        assertProblem(admin.postWithoutCsrf("/api/v1/admin/campaigns", json), 403, "CSRF_TOKEN_INVALID");
        assertThat(count("campaigns")).isZero();
    }

    private String publishedEffectiveStatus(Instant startsAt, Instant endsAt) {
        UUID id = createdId(startsAt, endsAt);
        addProduct(id);
        HttpResponse<String> response = admin.post("/api/v1/admin/campaigns/" + id + "/publish", "");
        assertThat(response.statusCode()).isEqualTo(200);
        return JSON.readTree(response.body()).get("effectiveStatus").asString();
    }

    private void addProduct(UUID campaignId) {
        jdbcClient.sql("""
                        INSERT INTO campaign_products (campaign_id, product_id, sale_price)
                        VALUES (:campaignId, :productId, :salePrice)
                        """)
                .param("campaignId", campaignId)
                .param("productId", testData.createProductWithStock(10))
                .param("salePrice", new BigDecimal("10.00"))
                .update();
    }

    private UUID createdId(Instant startsAt, Instant endsAt) {
        HttpResponse<String> response = create("Sale", startsAt, endsAt);
        assertThat(response.statusCode()).isEqualTo(201);
        return UUID.fromString(JSON.readTree(response.body()).get("id").asString());
    }

    private HttpResponse<String> create(String name, Instant startsAt, Instant endsAt) {
        return admin.post("/api/v1/admin/campaigns", campaignJson(name, startsAt, endsAt));
    }

    private static String campaignJson(String name, Instant startsAt, Instant endsAt) {
        return "{\"name\":\"" + name + "\",\"startsAt\":\"" + startsAt + "\",\"endsAt\":\"" + endsAt + "\"}";
    }

    /** Relative to the database clock, which decides the effective status. */
    private Instant hoursFromNow(int hours) {
        return jdbcClient.sql("SELECT clock_timestamp()").query(OffsetDateTime.class).single()
                .toInstant().plus(hours, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
    }

    private static String field(HttpResponse<String> response, String name) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body()).get(name).asString();
    }

    private String status(UUID id) {
        return jdbcClient.sql("SELECT status FROM campaigns WHERE id = :id").param("id", id)
                .query(String.class).single();
    }

    private long count(String table) {
        return jdbcClient.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.body()).contains("\"code\":\"" + code + "\"");
    }
}
