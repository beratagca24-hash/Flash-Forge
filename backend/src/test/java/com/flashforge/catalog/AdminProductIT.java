package com.flashforge.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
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

/** CAT-001: product creation and update through the admin API, logged in for real. */
class AdminProductIT extends PostgresIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PASSWORD = "admin-test-password";

    @LocalServerPort
    private int port;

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
    void createsAProductWithAnEmptyInventoryRow() {
        HttpResponse<String> response = create("FF-1001", "1299.9", "TRY");

        assertThat(response.statusCode()).isEqualTo(201);
        JsonNode body = JSON.readTree(response.body());
        UUID id = UUID.fromString(body.get("id").asString());
        assertThat(response.headers().firstValue("Location")).hasValue("/api/v1/products/" + id);
        assertThat(body.get("sku").asString()).isEqualTo("FF-1001");
        assertThat(body.get("unitPrice").isString()).isTrue();
        assertThat(body.get("unitPrice").asString()).isEqualTo("1299.90");
        assertThat(body.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(jdbcClient.sql("SELECT on_hand_quantity || '/' || reserved_quantity FROM inventory WHERE product_id = :id")
                .param("id", id).query(String.class).single()).isEqualTo("0/0");
    }

    @Test
    void rejectsADuplicateSku() {
        create("FF-1001", "10", "TRY");

        assertProblem(create("FF-1001", "20", "TRY"), 409, "PRODUCT_SKU_ALREADY_EXISTS");
        assertThat(count("products")).isEqualTo(1);
        assertThat(count("inventory")).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"sku\":\"A\",\"name\":\"N\",\"unitPrice\":\"-1\",\"currency\":\"TRY\"}",
            "{\"sku\":\"A\",\"name\":\"N\",\"unitPrice\":\"1.999\",\"currency\":\"TRY\"}",
            "{\"sku\":\"A\",\"name\":\"N\",\"unitPrice\":\"12345678901\",\"currency\":\"TRY\"}",
            "{\"sku\":\"A\",\"name\":\"N\",\"unitPrice\":\"1\",\"currency\":\"try\"}",
            "{\"sku\":\"A\",\"name\":\"N\",\"unitPrice\":\"1\",\"currency\":\"ABC\"}",
            "{\"sku\":\"A\",\"name\":\" \",\"unitPrice\":\"1\",\"currency\":\"TRY\"}",
            "{\"name\":\"N\",\"unitPrice\":\"1\",\"currency\":\"TRY\"}",
            "{\"sku\":\"A\",\"name\":\"N\",\"currency\":\"TRY\"}",
            "{\"sku\":\"A\",\"name\":\"N\",\"unitPrice\":\"abc\",\"currency\":\"TRY\"}"})
    void rejectsInvalidInputWithoutWritingAnything(String json) {
        assertProblem(admin.post("/api/v1/admin/products", json), 400, "VALIDATION_FAILED");
        assertThat(count("products")).isZero();
    }

    @Test
    void rejectsAnSkuLongerThan64Characters() {
        assertProblem(create("S".repeat(65), "1", "TRY"), 400, "VALIDATION_FAILED");
    }

    /** A JDBC failure after the JPA insert rolls both back. */
    @Test
    void rollsTheProductBackWhenTheInventoryInsertFails() {
        jdbcClient.sql("""
                CREATE FUNCTION fail_inventory_insert() RETURNS trigger LANGUAGE plpgsql
                AS $$ BEGIN RAISE EXCEPTION 'forced inventory failure'; END; $$
                """).update();
        jdbcClient.sql("""
                CREATE TRIGGER fail_inventory_insert BEFORE INSERT ON inventory
                FOR EACH ROW EXECUTE FUNCTION fail_inventory_insert()
                """).update();
        try {
            assertProblem(create("FF-1001", "10", "TRY"), 500, "INTERNAL_ERROR");
        } finally {
            jdbcClient.sql("DROP TRIGGER fail_inventory_insert ON inventory").update();
            jdbcClient.sql("DROP FUNCTION fail_inventory_insert()").update();
        }

        assertThat(count("products")).isZero();
    }

    @Test
    void updatesTheGivenFieldsAndTheDatabaseTimestamp() {
        UUID id = createdId("FF-1001", "10", "TRY");

        HttpResponse<String> response = admin.patch("/api/v1/admin/products/" + id,
                "{\"name\":\"Renamed\",\"unitPrice\":\"12.5\",\"status\":\"INACTIVE\"}");

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = JSON.readTree(response.body());
        assertThat(body.get("name").asString()).isEqualTo("Renamed");
        assertThat(body.get("unitPrice").asString()).isEqualTo("12.50");
        assertThat(body.get("status").asString()).isEqualTo("INACTIVE");
        assertThat(body.get("sku").asString()).isEqualTo("FF-1001");
        assertThat(jdbcClient.sql("SELECT updated_at > created_at FROM products WHERE id = :id")
                .param("id", id).query(Boolean.class).single()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "\"1\"", "\"inactive\"", "\"DELETED\"", "\"\"", "true"})
    void aStatusOtherThanAnEnumNameIsRejected(String status) {
        UUID id = createdId("FF-1001", "10", "TRY");

        assertProblem(admin.patch("/api/v1/admin/products/" + id, "{\"status\":" + status + "}"), 400,
                "VALIDATION_FAILED");
        assertThat(jdbcClient.sql("SELECT status FROM products WHERE id = :id").param("id", id)
                .query(String.class).single()).isEqualTo("ACTIVE");
    }

    @Test
    void anUnknownProductIsNotFound() {
        assertProblem(admin.patch("/api/v1/admin/products/" + UUID.randomUUID(), "{\"name\":\"X\"}"),
                404, "PRODUCT_NOT_FOUND");
    }

    @Test
    void thePriceMustStayAtOrAboveTheSalePriceOfAnOpenCampaign() {
        UUID id = createdId("FF-1001", "100", "TRY");
        addToCampaign(id, "PUBLISHED", "1 day", "80.00");

        assertProblem(admin.patch("/api/v1/admin/products/" + id, "{\"unitPrice\":\"79.99\"}"), 400,
                "VALIDATION_FAILED");
        assertThat(admin.patch("/api/v1/admin/products/" + id, "{\"unitPrice\":\"80\"}").statusCode()).isEqualTo(200);
        assertThat(jdbcClient.sql("SELECT unit_price FROM products WHERE id = :id").param("id", id)
                .query(BigDecimal.class).single()).isEqualByComparingTo("80");
    }

    @Test
    void endedCampaignsDoNotLimitThePrice() {
        UUID id = createdId("FF-1001", "100", "TRY");
        addToCampaign(id, "ENDED", "1 day", "90.00");
        addToCampaign(id, "PUBLISHED", "-1 hour", "95.00");

        assertThat(admin.patch("/api/v1/admin/products/" + id, "{\"unitPrice\":\"50\"}").statusCode()).isEqualTo(200);
    }

    @Test
    void a04ACustomerCannotCreateProducts() {
        testData.createUser("customer@example.test", "CUSTOMER", PASSWORD);
        try (ApiClient customer = new ApiClient(port).login("customer@example.test", PASSWORD)) {
            assertProblem(customer.post("/api/v1/admin/products", productJson("FF-1", "1", "TRY")), 403,
                    "ACCESS_DENIED");
        }
        assertThat(count("products")).isZero();
    }

    @Test
    void a05CreatingAProductNeedsTheCsrfToken() {
        assertProblem(admin.postWithoutCsrf("/api/v1/admin/products", productJson("FF-1", "1", "TRY")), 403,
                "CSRF_TOKEN_INVALID");
        assertThat(count("products")).isZero();
    }

    private void addToCampaign(UUID productId, String status, String endsIn, String salePrice) {
        UUID campaignId = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO campaigns (id, name, starts_at, ends_at, status)
                        VALUES (:id, 'Test', clock_timestamp() - INTERVAL '2 days',
                                clock_timestamp() + CAST(:endsIn AS interval), :status)
                        """)
                .param("id", campaignId).param("endsIn", endsIn).param("status", status).update();
        jdbcClient.sql("""
                        INSERT INTO campaign_products (campaign_id, product_id, sale_price)
                        VALUES (:campaignId, :productId, :salePrice)
                        """)
                .param("campaignId", campaignId).param("productId", productId)
                .param("salePrice", new BigDecimal(salePrice)).update();
    }

    private UUID createdId(String sku, String price, String currency) {
        HttpResponse<String> response = create(sku, price, currency);
        assertThat(response.statusCode()).isEqualTo(201);
        return UUID.fromString(JSON.readTree(response.body()).get("id").asString());
    }

    private HttpResponse<String> create(String sku, String price, String currency) {
        return admin.post("/api/v1/admin/products", productJson(sku, price, currency));
    }

    private static String productJson(String sku, String price, String currency) {
        return "{\"sku\":\"" + sku + "\",\"name\":\"Demo Product\",\"unitPrice\":\"" + price
                + "\",\"currency\":\"" + currency + "\"}";
    }

    private long count(String table) {
        return jdbcClient.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.body()).contains("\"code\":\"" + code + "\"");
    }
}
