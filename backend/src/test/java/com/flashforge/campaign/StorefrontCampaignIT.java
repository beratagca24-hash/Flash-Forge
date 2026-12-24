package com.flashforge.campaign;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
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

/**
 * CAM-004: the storefront campaign views ({@code GET /campaigns/active}, {@code GET /campaigns/{campaignId}},
 * {@code ApiSpecification.md} §4.3, §4.4). Public. A draft is never visible (C-05); the effective status comes from
 * the database clock; regular and sale prices are separate strings; no admin field leaks.
 */
class StorefrontCampaignIT extends PostgresIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String ACTIVE = "/api/v1/campaigns/active";
    private static final String DETAIL = "/api/v1/campaigns/";
    private static final Set<String> CAMPAIGN_FIELDS =
            Set.of("id", "name", "startsAt", "endsAt", "effectiveStatus", "offers");
    private static final Set<String> OFFER_FIELDS = Set.of("productId", "sku", "name", "unitPrice", "salePrice",
            "currency", "maxQuantityPerCustomer");

    @LocalServerPort
    private int port;

    private ApiClient anonymous;

    @BeforeEach
    void openClient() {
        anonymous = new ApiClient(port);
    }

    @AfterEach
    void closeClient() {
        anonymous.close();
    }

    // ---- C-05: a draft is never visible ----

    /** C-05: a draft is {@code 404 CAMPAIGN_NOT_FOUND}, exactly like an unknown campaign, even inside its range. */
    @Test
    void aDraftCampaignIsNotFound() {
        UUID draft = campaign("Draft", "DRAFT", "-1 hour", "+1 hour");
        addOffer(draft, product("FF-1", "Lamp", "100.00", "ACTIVE"), "80.00", null);

        assertProblem(anonymous.get(DETAIL + draft), 404, "CAMPAIGN_NOT_FOUND");
        assertThat(ids(okPage(anonymous.get(ACTIVE)))).isEmpty();
    }

    @Test
    void aDraftIsNotVisibleToALoggedInCustomerOrAdminEither() {
        UUID draft = campaign("Draft", "DRAFT", "-1 hour", "+1 hour");
        testData.createUser("customer@example.test", "CUSTOMER", "customer-test-password");
        testData.createUser("admin@example.test", "ADMIN", "admin-test-password");

        try (ApiClient customer = new ApiClient(port).login("customer@example.test", "customer-test-password");
                ApiClient admin = new ApiClient(port).login("admin@example.test", "admin-test-password")) {
            assertProblem(customer.get(DETAIL + draft), 404, "CAMPAIGN_NOT_FOUND");
            assertProblem(admin.get(DETAIL + draft), 404, "CAMPAIGN_NOT_FOUND");
            assertThat(ids(okPage(admin.get(ACTIVE)))).isEmpty();
        }
    }

    // ---- active campaigns ----

    @Test
    void theActiveListHoldsOnlyPublishedCampaignsInsideTheirRangeOnTheDatabaseClock() {
        UUID active = campaign("Active", "PUBLISHED", "-1 hour", "+1 hour");
        campaign("Scheduled", "PUBLISHED", "+1 hour", "+2 hours");
        campaign("Past", "PUBLISHED", "-2 hours", "-1 hour");
        campaign("Ended early", "ENDED", "-1 hour", "+1 hour");
        campaign("Draft", "DRAFT", "-1 hour", "+1 hour");

        JsonNode page = okPage(anonymous.get(ACTIVE));

        assertThat(ids(page)).containsExactly(active.toString());
        assertThat(page.get("totalElements").asLong()).isEqualTo(1);
        assertThat(page.get("totalPages").asInt()).isEqualTo(1);
        assertThat(page.get("page").asInt()).isZero();
        assertThat(page.get("size").asInt()).isEqualTo(20);
        JsonNode item = page.get("items").get(0);
        assertThat(Set.copyOf(item.propertyNames())).isEqualTo(CAMPAIGN_FIELDS);
        assertThat(item.get("effectiveStatus").asString()).isEqualTo("ACTIVE");
        assertThat(item.get("name").asString()).isEqualTo("Active");
        assertThat(item.get("startsAt").asString()).endsWith("Z");
        assertThat(item.get("endsAt").asString()).endsWith("Z");
    }

    /** Regular and campaign prices are distinct string fields; only products customers see are offered. */
    @Test
    void offersShowTheRegularAndTheSalePriceSeparately() {
        UUID campaign = campaign("Active", "PUBLISHED", "-1 hour", "+1 hour");
        UUID lamp = product("FF-LAMP", "Lamp", "1299.9", "ACTIVE");
        UUID chair = product("FF-CHAIR", "Chair", "500.00", "ACTIVE");
        UUID hidden = product("FF-HIDDEN", "Archived desk", "50.00", "ARCHIVED");
        addOffer(campaign, lamp, "999.5", 2);
        addOffer(campaign, chair, "500.00", null);
        addOffer(campaign, hidden, "40.00", null);

        JsonNode offers = okPage(anonymous.get(ACTIVE)).get("items").get(0).get("offers");

        assertThat(offers.size()).isEqualTo(2);
        JsonNode first = offers.get(0);
        JsonNode second = offers.get(1);
        assertThat(Set.copyOf(first.propertyNames())).isEqualTo(OFFER_FIELDS);
        assertThat(first.get("productId").asString()).isEqualTo(chair.toString());
        assertThat(first.get("maxQuantityPerCustomer").isNull()).isTrue();
        assertThat(second.get("productId").asString()).isEqualTo(lamp.toString());
        assertThat(second.get("sku").asString()).isEqualTo("FF-LAMP");
        assertThat(second.get("name").asString()).isEqualTo("Lamp");
        assertThat(second.get("unitPrice").isString()).isTrue();
        assertThat(second.get("salePrice").isString()).isTrue();
        assertThat(second.get("unitPrice").asString()).isEqualTo("1299.90");
        assertThat(second.get("salePrice").asString()).isEqualTo("999.50");
        assertThat(second.get("currency").asString()).isEqualTo("TRY");
        assertThat(second.get("maxQuantityPerCustomer").asInt()).isEqualTo(2);
    }

    @Test
    void theActiveListIsPagedAndSorted() {
        UUID soon = campaign("Bravo", "PUBLISHED", "-1 hour", "+1 hour");
        UUID later = campaign("Alpha", "PUBLISHED", "-1 hour", "+3 hours");
        UUID latest = campaign("Charlie", "PUBLISHED", "-2 hours", "+5 hours");
        for (UUID campaign : List.of(soon, later, latest)) {
            addOffer(campaign, product("FF-" + campaign, "Product " + campaign, "10.00", "ACTIVE"), "5.00", null);
        }

        JsonNode first = okPage(anonymous.get(ACTIVE + "?size=2"));
        JsonNode second = okPage(anonymous.get(ACTIVE + "?size=2&page=1"));

        assertThat(ids(first)).containsExactly(soon.toString(), later.toString());
        assertThat(ids(second)).containsExactly(latest.toString());
        assertThat(first.get("totalElements").asLong()).isEqualTo(3);
        assertThat(first.get("totalPages").asInt()).isEqualTo(2);
        assertThat(second.get("items").get(0).get("offers").size()).isEqualTo(1);
        assertThat(ids(okPage(anonymous.get(ACTIVE + "?sort=name"))))
                .containsExactly(later.toString(), soon.toString(), latest.toString());
        assertThat(ids(okPage(anonymous.get(ACTIVE + "?sort=startsAt,desc"))))
                .containsExactly(later.toString(), soon.toString(), latest.toString());
        assertThat(ids(okPage(anonymous.get(ACTIVE + "?sort=endsAt,desc"))))
                .containsExactly(latest.toString(), later.toString(), soon.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"size=101", "size=0", "page=-1", "sort=status", "sort=ends_at", "status=ACTIVE",
            "q=lamp"})
    void theActiveListRefusesAParameterOutsideTheAllowlist(String query) {
        assertProblem(anonymous.get(ACTIVE + "?" + query), 400, "VALIDATION_FAILED");
    }

    // ---- detail ----

    @Test
    void theDetailShowsTheEffectiveStatusOfAPublishedOrEndedCampaign() {
        UUID scheduled = campaign("Scheduled", "PUBLISHED", "+1 hour", "+2 hours");
        UUID active = campaign("Active", "PUBLISHED", "-1 hour", "+1 hour");
        UUID past = campaign("Past", "PUBLISHED", "-2 hours", "-1 hour");
        UUID endedEarly = campaign("Ended early", "ENDED", "-1 hour", "+1 hour");

        assertThat(detail(scheduled).get("effectiveStatus").asString()).isEqualTo("SCHEDULED");
        assertThat(detail(active).get("effectiveStatus").asString()).isEqualTo("ACTIVE");
        assertThat(detail(past).get("effectiveStatus").asString()).isEqualTo("ENDED");
        assertThat(detail(endedEarly).get("effectiveStatus").asString()).isEqualTo("ENDED");
    }

    @Test
    void theDetailHasTheCampaignFieldsAndItsVisibleOffersOnly() {
        UUID campaign = campaign("Winter sale", "PUBLISHED", "-1 hour", "+1 hour");
        UUID lamp = product("FF-LAMP", "Lamp", "100.00", "ACTIVE");
        addOffer(campaign, lamp, "75.00", null);
        addOffer(campaign, product("FF-OFF", "Inactive", "10.00", "INACTIVE"), "5.00", null);

        JsonNode body = detail(campaign);

        assertThat(Set.copyOf(body.propertyNames())).isEqualTo(CAMPAIGN_FIELDS);
        assertThat(body.get("id").asString()).isEqualTo(campaign.toString());
        assertThat(body.get("name").asString()).isEqualTo("Winter sale");
        assertThat(body.get("offers").size()).isEqualTo(1);
        JsonNode offer = body.get("offers").get(0);
        assertThat(Set.copyOf(offer.propertyNames())).isEqualTo(OFFER_FIELDS);
        assertThat(offer.get("productId").asString()).isEqualTo(lamp.toString());
        assertThat(offer.get("unitPrice").asString()).isEqualTo("100.00");
        assertThat(offer.get("salePrice").asString()).isEqualTo("75.00");
    }

    /** An ended campaign stays readable with its offers, so a customer with a reservation still sees its terms. */
    @Test
    void anEndedCampaignKeepsItsOffers() {
        UUID campaign = campaign("Over", "ENDED", "-2 hours", "-1 hour");
        addOffer(campaign, product("FF-1", "Lamp", "100.00", "ACTIVE"), "75.00", 1);

        JsonNode body = detail(campaign);

        assertThat(body.get("effectiveStatus").asString()).isEqualTo("ENDED");
        assertThat(body.get("offers").get(0).get("salePrice").asString()).isEqualTo("75.00");
    }

    @Test
    void anUnknownCampaignIsNotFoundAndAnInvalidIdIsRefused() {
        assertProblem(anonymous.get(DETAIL + UUID.randomUUID()), 404, "CAMPAIGN_NOT_FOUND");
        assertProblem(anonymous.get(DETAIL + "not-a-uuid"), 400, "VALIDATION_FAILED");
    }

    // ---- the database clock and the lifecycle ----

    /** At {@code ends_at} on the database clock the campaign leaves the active list and its detail turns ENDED. */
    @Test
    void aCampaignEndsAtItsEndOnTheDatabaseClock() {
        UUID campaign = campaign("Ending", "PUBLISHED", "-1 hour", "+2 seconds");
        assertThat(ids(okPage(anonymous.get(ACTIVE)))).containsExactly(campaign.toString());

        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(200)).untilAsserted(() -> {
            assertThat(ids(okPage(anonymous.get(ACTIVE)))).isEmpty();
            assertThat(detail(campaign).get("effectiveStatus").asString()).isEqualTo("ENDED");
        });
    }

    /** At {@code starts_at} a scheduled campaign joins the active list. */
    @Test
    void aScheduledCampaignBecomesActiveAtItsStart() {
        UUID campaign = campaign("Starting", "PUBLISHED", "+2 seconds", "+1 hour");
        assertThat(ids(okPage(anonymous.get(ACTIVE)))).isEmpty();
        assertThat(detail(campaign).get("effectiveStatus").asString()).isEqualTo("SCHEDULED");

        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(200)).untilAsserted(() -> {
            assertThat(ids(okPage(anonymous.get(ACTIVE)))).containsExactly(campaign.toString());
            assertThat(detail(campaign).get("effectiveStatus").asString()).isEqualTo("ACTIVE");
        });
    }

    /** Published by the Admin: visible; ended early by the Admin: out of the active list, detail ENDED. */
    @Test
    void theAdminLifecycleDecidesWhatCustomersSee() {
        testData.createUser("admin@example.test", "ADMIN", "admin-test-password");
        UUID campaign = campaign("Lifecycle", "DRAFT", "-1 hour", "+1 hour");
        addOffer(campaign, product("FF-1", "Lamp", "100.00", "ACTIVE"), "75.00", null);

        try (ApiClient admin = new ApiClient(port).login("admin@example.test", "admin-test-password")) {
            assertProblem(anonymous.get(DETAIL + campaign), 404, "CAMPAIGN_NOT_FOUND");

            assertThat(admin.post("/api/v1/admin/campaigns/" + campaign + "/publish", null).statusCode())
                    .isEqualTo(200);
            assertThat(ids(okPage(anonymous.get(ACTIVE)))).containsExactly(campaign.toString());
            assertThat(detail(campaign).get("effectiveStatus").asString()).isEqualTo("ACTIVE");

            assertThat(admin.post("/api/v1/admin/campaigns/" + campaign + "/end", null).statusCode())
                    .isEqualTo(200);
            assertThat(ids(okPage(anonymous.get(ACTIVE)))).isEmpty();
            assertThat(detail(campaign).get("effectiveStatus").asString()).isEqualTo("ENDED");
        }
    }

    // ---- helpers ----

    /** A campaign whose range is given relative to the database clock, e.g. {@code "-1 hour"}, {@code "+2 seconds"}. */
    private UUID campaign(String name, String status, String startsIn, String endsIn) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO campaigns (id, name, starts_at, ends_at, status)
                        VALUES (:id, :name, clock_timestamp() + CAST(:startsIn AS interval),
                                clock_timestamp() + CAST(:endsIn AS interval), :status)
                        """)
                .param("id", id)
                .param("name", name)
                .param("startsIn", startsIn)
                .param("endsIn", endsIn)
                .param("status", status)
                .update();
        return id;
    }

    private UUID product(String sku, String name, String unitPrice, String status) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO products (id, sku, name, unit_price, currency, status)
                        VALUES (:id, :sku, :name, :unitPrice, 'TRY', :status)
                        """)
                .param("id", id)
                .param("sku", sku)
                .param("name", name)
                .param("unitPrice", new BigDecimal(unitPrice))
                .param("status", status)
                .update();
        return id;
    }

    private void addOffer(UUID campaignId, UUID productId, String salePrice, Integer limit) {
        testData.addToCampaign(campaignId, productId, new BigDecimal(salePrice));
        if (limit != null) {
            testData.setCustomerLimit(campaignId, productId, limit);
        }
    }

    private JsonNode detail(UUID campaignId) {
        HttpResponse<String> response = anonymous.get(DETAIL + campaignId);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static JsonNode okPage(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static List<String> ids(JsonNode page) {
        List<String> ids = new ArrayList<>();
        page.get("items").forEach(item -> ids.add(item.get("id").asString()));
        return ids;
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(JSON.readTree(response.body()).get("code").asString()).isEqualTo(code);
    }
}
