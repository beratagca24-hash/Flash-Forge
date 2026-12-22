package com.flashforge.campaign;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.flashforge.support.ApiClient;
import com.flashforge.support.PostgresIntegrationTest;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * CAM-002: a product's price and limit in a campaign, through the admin API (C-10 – C-12, Q-05). Since CAM-003 the
 * per-customer limit is enabled; Q-06 (the limit refused while the feature is off) is
 * {@code CampaignOfferAdministrationTest} and {@code CampaignOfferTest}.
 */
class CampaignOfferIT extends PostgresIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PASSWORD = "admin-test-password";

    @LocalServerPort
    private int port;

    @Autowired
    private DataSource dataSource;

    private ApiClient admin;
    private UUID campaignId;
    private UUID productId;

    @BeforeEach
    void setUp() {
        testData.createUser("admin@example.test", "ADMIN", PASSWORD);
        admin = new ApiClient(port).login("admin@example.test", PASSWORD);
        campaignId = testData.createDraftCampaign();
        productId = testData.createProductWithStock(10);
        setUnitPrice(productId, "100.00");
    }

    @AfterEach
    void closeClient() {
        admin.close();
    }

    @Test
    void addsTheProductAndThenReplacesItsPrice() {
        HttpResponse<String> added = put(campaignId, productId, "{\"salePrice\":\"79.9\"}");

        assertThat(added.statusCode()).isEqualTo(200);
        JsonNode body = JSON.readTree(added.body());
        assertThat(body.get("campaignId").asString()).isEqualTo(campaignId.toString());
        assertThat(body.get("productId").asString()).isEqualTo(productId.toString());
        assertThat(body.get("salePrice").isString()).isTrue();
        assertThat(body.get("salePrice").asString()).isEqualTo("79.90");
        assertThat(body.get("maxQuantityPerCustomer").isNull()).isTrue();

        assertThat(put(campaignId, productId, "{\"salePrice\":\"60\"}").statusCode()).isEqualTo(200);

        assertThat(storedSalePrice()).isEqualByComparingTo("60.00");
        assertThat(jdbcClient.sql("SELECT count(*) FROM campaign_products").query(Long.class).single()).isEqualTo(1);
    }

    /** C-10 and C-11: the price must be above zero and must not exceed the unit price. */
    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "100.01", "1.999", "\"cheap\""})
    void rejectsAnInvalidSalePrice(String salePrice) {
        assertProblem(put(campaignId, productId, "{\"salePrice\":" + salePrice + "}"), 400, "VALIDATION_FAILED");
        assertThat(jdbcClient.sql("SELECT count(*) FROM campaign_products").query(Long.class).single()).isZero();
    }

    /** C-11: a sale price equal to the unit price is accepted. */
    @Test
    void acceptsASalePriceEqualToTheUnitPrice() {
        assertThat(put(campaignId, productId, "{\"salePrice\":\"100.00\"}").statusCode()).isEqualTo(200);
    }

    /** Q-05 (API part): with the feature enabled (CAM-003), a limit of zero or below is refused. */
    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void rejectsANonPositiveLimit(int limit) {
        assertProblem(put(campaignId, productId, "{\"salePrice\":\"50\",\"maxQuantityPerCustomer\":" + limit + "}"),
                400, "VALIDATION_FAILED");
        assertThat(jdbcClient.sql("SELECT count(*) FROM campaign_products").query(Long.class).single()).isZero();
    }

    /**
     * CAM-003: a positive limit is stored and returned; it can be changed, also while the campaign is published, and
     * removed again ({@code null} = no limit).
     */
    @Test
    void storesChangesAndRemovesALimit() {
        HttpResponse<String> limited = put(campaignId, productId, "{\"salePrice\":\"50\",\"maxQuantityPerCustomer\":2}");
        assertThat(limited.statusCode()).as(limited.body()).isEqualTo(200);
        assertThat(JSON.readTree(limited.body()).get("maxQuantityPerCustomer").asInt()).isEqualTo(2);
        assertThat(storedLimit()).isEqualTo(2);

        assertThat(admin.post("/api/v1/admin/campaigns/" + campaignId + "/publish", "").statusCode()).isEqualTo(200);
        assertThat(put(campaignId, productId, "{\"salePrice\":\"50\",\"maxQuantityPerCustomer\":1}").statusCode())
                .isEqualTo(200);
        assertThat(storedLimit()).isEqualTo(1);

        HttpResponse<String> unlimited = put(campaignId, productId, "{\"salePrice\":\"50\"}");
        assertThat(unlimited.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(unlimited.body()).get("maxQuantityPerCustomer").isNull()).isTrue();
        assertThat(storedLimit()).isNull();
    }

    @Test
    void anEndedCampaignCannotTakeProducts() {
        jdbcClient.sql("UPDATE campaigns SET status = 'ENDED' WHERE id = :id").param("id", campaignId).update();
        assertProblem(put(campaignId, productId, "{\"salePrice\":\"50\"}"), 409, "CAMPAIGN_INVALID_TRANSITION");

        UUID expired = testData.createDraftCampaign();
        jdbcClient.sql("""
                        UPDATE campaigns SET status = 'PUBLISHED', starts_at = clock_timestamp() - interval '2 hours',
                                             ends_at = clock_timestamp() - interval '1 hour'
                         WHERE id = :id
                        """).param("id", expired).update();
        assertProblem(put(expired, productId, "{\"salePrice\":\"50\"}"), 409, "CAMPAIGN_INVALID_TRANSITION");
    }

    @Test
    void aPublishedCampaignCanChangeItsPrices() {
        put(campaignId, productId, "{\"salePrice\":\"80\"}");
        assertThat(admin.post("/api/v1/admin/campaigns/" + campaignId + "/publish", "").statusCode()).isEqualTo(200);

        assertThat(put(campaignId, productId, "{\"salePrice\":\"70\"}").statusCode()).isEqualTo(200);
        assertThat(storedSalePrice()).isEqualByComparingTo("70.00");
    }

    @Test
    void unknownCampaignOrProductIsNotFound() {
        assertProblem(put(UUID.randomUUID(), productId, "{\"salePrice\":\"50\"}"), 404, "CAMPAIGN_NOT_FOUND");
        assertProblem(put(campaignId, UUID.randomUUID(), "{\"salePrice\":\"50\"}"), 404, "PRODUCT_NOT_FOUND");
    }

    @Test
    void writesNeedTheAdminRoleAndTheCsrfToken() {
        testData.createUser("customer@example.test", "CUSTOMER", PASSWORD);
        try (ApiClient customer = new ApiClient(port).login("customer@example.test", PASSWORD)) {
            assertProblem(customer.put(path(campaignId, productId), "{\"salePrice\":\"50\"}"), 403, "ACCESS_DENIED");
        }
        assertProblem(admin.putWithoutCsrf(path(campaignId, productId), "{\"salePrice\":\"50\"}"), 403,
                "CSRF_TOKEN_INVALID");
        assertThat(jdbcClient.sql("SELECT count(*) FROM campaign_products").query(Long.class).single()).isZero();
    }

    /**
     * C-12, sale price written while a price cut is in flight: the write waits for the product row lock and
     * then compares against the committed, lower unit price.
     */
    @Test
    void aSalePriceWriteWaitsForAConcurrentPriceCutAndSeesIt() throws Exception {
        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            execute(holder, "SELECT 1 FROM products WHERE id = ? FOR UPDATE", productId);
            execute(holder, "UPDATE products SET unit_price = 50.00 WHERE id = ?", productId);

            CompletableFuture<HttpResponse<String>> write =
                    CompletableFuture.supplyAsync(() -> put(campaignId, productId, "{\"salePrice\":\"80\"}"));
            awaitOneSessionWaitingForALock();
            holder.commit();

            assertProblem(write.get(15, TimeUnit.SECONDS), 400, "VALIDATION_FAILED");
        }
        assertThat(jdbcClient.sql("SELECT count(*) FROM campaign_products").query(Long.class).single()).isZero();
    }

    /**
     * C-12, price cut while a sale price write is in flight: the cut waits for the product row lock and then
     * sees the committed sale price, so {@code sale_price > unit_price} never appears.
     */
    @Test
    void aPriceCutWaitsForAConcurrentSalePriceWriteAndSeesIt() throws Exception {
        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            execute(holder, "SELECT 1 FROM products WHERE id = ? FOR UPDATE", productId);
            execute(holder, "INSERT INTO campaign_products (campaign_id, product_id, sale_price) VALUES (?, ?, 90.00)",
                    campaignId, productId);

            CompletableFuture<HttpResponse<String>> cut = CompletableFuture.supplyAsync(
                    () -> admin.patch("/api/v1/admin/products/" + productId, "{\"unitPrice\":\"80\"}"));
            awaitOneSessionWaitingForALock();
            holder.commit();

            assertProblem(cut.get(15, TimeUnit.SECONDS), 400, "VALIDATION_FAILED");
        }
        assertThat(jdbcClient.sql("SELECT unit_price FROM products WHERE id = :id").param("id", productId)
                .query(BigDecimal.class).single()).isEqualByComparingTo("100.00");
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
        throw new AssertionError("The request did not wait for the product row lock");
    }

    private static void execute(Connection connection, String sql, Object... parameters) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                statement.setObject(i + 1, parameters[i]);
            }
            statement.execute();
        }
    }

    private HttpResponse<String> put(UUID campaign, UUID product, String json) {
        return admin.put(path(campaign, product), json);
    }

    private static String path(UUID campaign, UUID product) {
        return "/api/v1/admin/campaigns/" + campaign + "/products/" + product;
    }

    private Integer storedLimit() {
        return jdbcClient.sql("""
                        SELECT max_quantity_per_customer FROM campaign_products WHERE campaign_id = :c AND product_id = :p
                        """)
                .param("c", campaignId).param("p", productId).query((rs, rowNum) -> rs.getObject(1, Integer.class))
                .list().getFirst();
    }

    private BigDecimal storedSalePrice() {
        return jdbcClient.sql("SELECT sale_price FROM campaign_products WHERE campaign_id = :c AND product_id = :p")
                .param("c", campaignId).param("p", productId).query(BigDecimal.class).single();
    }

    private void setUnitPrice(UUID product, String unitPrice) {
        jdbcClient.sql("UPDATE products SET unit_price = CAST(:price AS NUMERIC) WHERE id = :id")
                .param("price", unitPrice).param("id", product).update();
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.body()).contains("\"code\":\"" + code + "\"");
    }
}
