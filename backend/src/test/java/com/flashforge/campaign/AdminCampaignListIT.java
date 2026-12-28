package com.flashforge.campaign;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.flashforge.campaign.domain.CampaignStatus;
import com.flashforge.campaign.domain.EffectiveStatus;
import com.flashforge.campaign.infrastructure.CampaignListRepository;
import com.flashforge.shared.query.SortOrder;
import com.flashforge.support.ApiClient;
import com.flashforge.support.PostgresIntegrationTest;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** {@code GET /admin/campaigns} ({@code ApiSpecification.md} §5.5): every campaign, by its effective status. */
class AdminCampaignListIT extends PostgresIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PATH = "/api/v1/admin/campaigns";
    private static final String PASSWORD = "admin-test-password";
    private static final Instant START = Instant.parse("2026-12-20T10:00:00Z");
    private static final Instant END = Instant.parse("2026-12-20T12:00:00Z");

    @LocalServerPort
    private int port;

    @Autowired
    private CampaignListRepository repository;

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

    /** Drafts and ended campaigns, which the storefront list never shows, are here too. */
    @Test
    void showsEveryCampaignNewestFirst() {
        insertOneOfEach();

        JsonNode page = okPage(admin.get(PATH));

        assertThat(values(page, "name")).containsExactly("Stopped", "Over", "Running", "Planned", "Draft");
        assertThat(values(page, "status")).containsExactly("ENDED", "PUBLISHED", "PUBLISHED", "PUBLISHED", "DRAFT");
        assertThat(values(page, "effectiveStatus")).containsExactly("ENDED", "ENDED", "ACTIVE", "SCHEDULED", "DRAFT");
        assertThat(page.get("totalElements").asLong()).isEqualTo(5);
        JsonNode draft = page.get("items").get(4);
        assertThat(List.copyOf(draft.propertyNames())).containsExactlyInAnyOrder("id", "name", "startsAt", "endsAt",
                "status", "effectiveStatus", "createdAt", "updatedAt");
        assertThat(draft.get("createdAt").asString()).isEqualTo("2026-12-01T00:00:00Z");
        assertThat(draft.get("startsAt").asString()).endsWith("Z");
        // The same campaign, read alone, has the same status.
        JsonNode alone = JSON.readTree(admin.get(PATH + "/" + draft.get("id").asString()).body());
        assertThat(alone.get("effectiveStatus")).isEqualTo(draft.get("effectiveStatus"));
    }

    @ParameterizedTest
    @CsvSource({"DRAFT, Draft", "SCHEDULED, Planned", "ACTIVE, Running", "ENDED, Stopped;Over"})
    void filtersByTheEffectiveStatus(String status, String names) {
        insertOneOfEach();

        JsonNode page = okPage(admin.get(PATH + "?effectiveStatus=" + status));

        assertThat(values(page, "name")).containsExactly(names.split(";"));
        assertThat(page.get("totalElements").asLong()).isEqualTo(names.split(";").length);
    }

    @Test
    void isPagedAndSortable() {
        insertOneOfEach();

        JsonNode second = okPage(admin.get(PATH + "?size=2&page=1&sort=name"));
        assertThat(values(second, "name")).containsExactly("Planned", "Running");
        assertThat(second.get("totalPages").asInt()).isEqualTo(3);
        JsonNode pastTheEnd = okPage(admin.get(PATH + "?page=9"));
        assertThat(pastTheEnd.get("items").isEmpty()).isTrue();
        assertThat(pastTheEnd.get("totalElements").asLong()).isEqualTo(5);
    }

    /** Every field puts another campaign first, so a field that sorts by the wrong column is seen. */
    @ParameterizedTest
    @CsvSource({"createdAt, Stopped, Draft", "updatedAt, Running, Draft", "startsAt, Planned, Over",
            "endsAt, Long, Over", "name, Stopped, Draft"})
    void sortsByTheGivenField(String field, String last, String first) {
        insertOneOfEach();
        Instant now = Instant.now();
        insert("Long", CampaignStatus.PUBLISHED, now.minusSeconds(60), now.plusSeconds(86_400), "2026-12-02T12:00:00Z");
        // The trigger sets updated_at.
        jdbcClient.sql("UPDATE campaigns SET name = name WHERE name = 'Running'").update();

        assertThat(values(okPage(admin.get(PATH + "?sort=" + field)), "name")).startsWith(first).hasSize(6);
        assertThat(values(okPage(admin.get(PATH + "?sort=" + field + ",desc")), "name")).startsWith(last).hasSize(6);
    }

    /** The condition in SQL and {@link EffectiveStatus#of} are the same rule, also exactly at both ends. */
    @ParameterizedTest
    @ValueSource(strings = {"2026-12-20T09:59:59.999999Z", "2026-12-20T10:00:00Z", "2026-12-20T11:00:00Z",
            "2026-12-20T11:59:59.999999Z", "2026-12-20T12:00:00Z", "2026-12-20T12:00:00.000001Z"})
    void theFilterAndTheShownStatusAgreeAtEveryInstant(String instant) {
        Instant now = Instant.parse(instant);
        for (CampaignStatus stored : CampaignStatus.values()) {
            insert(stored.name(), stored, START, END, "2026-12-01T00:00:00Z");
        }

        for (CampaignStatus stored : CampaignStatus.values()) {
            EffectiveStatus expected = EffectiveStatus.of(stored, START, END, now);
            for (EffectiveStatus filter : EffectiveStatus.values()) {
                assertThat(repository.findPage(filter, now, SortOrder.ascending("name"), 10, 0))
                        .as(stored + " filtered by " + filter)
                        .filteredOn(row -> row.status() == stored).hasSize(filter == expected ? 1 : 0);
            }
        }
        Map<EffectiveStatus, Long> counts = repository.countByEffectiveStatus(now);
        for (EffectiveStatus status : EffectiveStatus.values()) {
            assertThat(counts.get(status)).as(status.name()).isEqualTo(repository.count(status, now));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"effectiveStatus=PUBLISHED", "effectiveStatus=active", "effectiveStatus=",
            "effectiveStatus=DRAFT&effectiveStatus=ENDED", "status=DRAFT", "sort=status", "sort=created_at",
            "size=101", "page=-1", "name=x"})
    void refusesParametersOutsideTheAllowlist(String query) {
        assertProblem(admin.get(PATH + "?" + query), 400, "VALIDATION_FAILED");
    }

    @Test
    void onlyAnAdminSeesTheList() {
        testData.createUser("customer@example.test", "CUSTOMER", PASSWORD);
        insertOneOfEach();

        try (ApiClient customer = new ApiClient(port).login("customer@example.test", PASSWORD);
                ApiClient anonymous = new ApiClient(port)) {
            HttpResponse<String> refused = customer.get(PATH);
            assertProblem(refused, 403, "ACCESS_DENIED");
            assertThat(refused.body()).doesNotContain("Draft");
            assertProblem(anonymous.get(PATH), 401, "AUTHENTICATION_REQUIRED");
        }
    }

    /** Created one day apart, in this order. */
    private void insertOneOfEach() {
        Instant now = Instant.now();
        insert("Draft", CampaignStatus.DRAFT, now.minusSeconds(3600), now.plusSeconds(3600), "2026-12-01T00:00:00Z");
        insert("Planned", CampaignStatus.PUBLISHED, now.plusSeconds(3600), now.plusSeconds(7200),
                "2026-12-02T00:00:00Z");
        insert("Running", CampaignStatus.PUBLISHED, now.minusSeconds(3600), now.plusSeconds(3600),
                "2026-12-03T00:00:00Z");
        insert("Over", CampaignStatus.PUBLISHED, now.minusSeconds(7200), now.minusSeconds(3600),
                "2026-12-04T00:00:00Z");
        insert("Stopped", CampaignStatus.ENDED, now.minusSeconds(3600), now.plusSeconds(3600),
                "2026-12-05T00:00:00Z");
    }

    private void insert(String name, CampaignStatus status, Instant startsAt, Instant endsAt, String createdAt) {
        jdbcClient.sql("""
                        INSERT INTO campaigns (id, name, starts_at, ends_at, status, created_at)
                        VALUES (:id, :name, :startsAt, :endsAt, :status, CAST(:createdAt AS timestamptz))
                        """)
                .param("id", UUID.randomUUID()).param("name", name)
                .param("startsAt", OffsetDateTime.ofInstant(startsAt, ZoneOffset.UTC))
                .param("endsAt", OffsetDateTime.ofInstant(endsAt, ZoneOffset.UTC))
                .param("status", status.name()).param("createdAt", createdAt)
                .update();
    }

    private static JsonNode okPage(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static List<String> values(JsonNode page, String field) {
        List<String> values = new ArrayList<>();
        page.get("items").forEach(item -> values.add(item.get(field).asString()));
        return values;
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(JSON.readTree(response.body()).get("code").asString()).isEqualTo(code);
    }
}
