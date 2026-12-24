package com.flashforge.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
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
 * CAT-002: the storefront product list and detail ({@code GET /products}, {@code GET /products/{productId}},
 * {@code ApiSpecification.md} §4.1, §4.2). Public; only active products are listed or shown; no internal field; the
 * list is paged ({@code size} ≤ 100) with an allowlist of parameters.
 */
class StorefrontProductIT extends PostgresIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String LIST = "/api/v1/products";
    private static final Set<String> LIST_FIELDS = Set.of("id", "sku", "name", "unitPrice", "currency", "status");
    private static final Set<String> DETAIL_FIELDS =
            Set.of("id", "sku", "name", "description", "unitPrice", "currency", "status");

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

    // ---- list ----

    @Test
    void anAnonymousClientSeesOnlyActiveProductsWithoutInternalFields() {
        UUID active = product("FF-1", "Lamp", "1299.9", "ACTIVE");
        product("FF-2", "Inactive chair", "10.00", "INACTIVE");
        product("FF-3", "Archived desk", "20.00", "ARCHIVED");
        stock(active, 7, 2);

        JsonNode page = okPage(anonymous.get(LIST));

        assertThat(page.get("totalElements").asLong()).isEqualTo(1);
        assertThat(page.get("totalPages").asInt()).isEqualTo(1);
        assertThat(page.get("page").asInt()).isZero();
        assertThat(page.get("size").asInt()).isEqualTo(20);
        JsonNode item = page.get("items").get(0);
        assertThat(fieldNames(item)).isEqualTo(LIST_FIELDS);
        assertThat(item.get("id").asString()).isEqualTo(active.toString());
        assertThat(item.get("sku").asString()).isEqualTo("FF-1");
        assertThat(item.get("name").asString()).isEqualTo("Lamp");
        assertThat(item.get("unitPrice").isString()).isTrue();
        assertThat(item.get("unitPrice").asString()).isEqualTo("1299.90");
        assertThat(item.get("currency").asString()).isEqualTo("TRY");
        assertThat(item.get("status").asString()).isEqualTo("ACTIVE");
    }

    @Test
    void aDeactivatedProductLeavesTheListAndComesBackWhenReactivated() {
        UUID product = product("FF-1", "Lamp", "10.00", "ACTIVE");

        setStatus(product, "INACTIVE");
        assertThat(ids(okPage(anonymous.get(LIST)))).isEmpty();
        assertProblem(anonymous.get(LIST + "/" + product), 404, "PRODUCT_NOT_FOUND");

        setStatus(product, "ACTIVE");
        assertThat(ids(okPage(anonymous.get(LIST)))).containsExactly(product.toString());
        assertThat(anonymous.get(LIST + "/" + product).statusCode()).isEqualTo(200);
    }

    @Test
    void theListIsPagedByNameByDefault() {
        UUID c = product("FF-C", "Charlie", "3.00", "ACTIVE");
        UUID a = product("FF-A", "Alpha", "1.00", "ACTIVE");
        UUID b = product("FF-B", "Bravo", "2.00", "ACTIVE");
        product("FF-X", "Aardvark (inactive)", "1.00", "INACTIVE");

        JsonNode first = okPage(anonymous.get(LIST + "?size=2"));
        JsonNode second = okPage(anonymous.get(LIST + "?size=2&page=1"));
        JsonNode beyond = okPage(anonymous.get(LIST + "?size=2&page=7"));

        assertThat(ids(first)).containsExactly(a.toString(), b.toString());
        assertThat(ids(second)).containsExactly(c.toString());
        assertThat(ids(beyond)).isEmpty();
        for (JsonNode page : List.of(first, second, beyond)) {
            assertThat(page.get("totalElements").asLong()).isEqualTo(3);
            assertThat(page.get("totalPages").asInt()).isEqualTo(2);
            assertThat(page.get("size").asInt()).isEqualTo(2);
        }
        assertThat(second.get("page").asInt()).isEqualTo(1);
    }

    @Test
    void theLargestPageHasOneHundredProducts() {
        for (int i = 0; i < 101; i++) {
            product(String.format("FF-%03d", i), String.format("Product %03d", i), "1.00", "ACTIVE");
        }

        JsonNode page = okPage(anonymous.get(LIST + "?size=100"));

        assertThat(page.get("items").size()).isEqualTo(100);
        assertThat(page.get("totalElements").asLong()).isEqualTo(101);
        assertThat(page.get("totalPages").asInt()).isEqualTo(2);
        assertProblem(anonymous.get(LIST + "?size=101"), 400, "VALIDATION_FAILED");
    }

    @Test
    void theListIsSortedByAnAllowlistedField() {
        UUID cheap = product("FF-1", "Zebra", "1.00", "ACTIVE");
        UUID middle = product("FF-2", "Yak", "5.00", "ACTIVE");
        UUID expensive = product("FF-3", "Xerus", "9.00", "ACTIVE");

        assertThat(ids(okPage(anonymous.get(LIST + "?sort=unitPrice,desc"))))
                .containsExactly(expensive.toString(), middle.toString(), cheap.toString());
        assertThat(ids(okPage(anonymous.get(LIST + "?sort=unitPrice"))))
                .containsExactly(cheap.toString(), middle.toString(), expensive.toString());
        assertThat(ids(okPage(anonymous.get(LIST + "?sort=name,DESC"))))
                .containsExactly(cheap.toString(), middle.toString(), expensive.toString());
        assertThat(ids(okPage(anonymous.get(LIST + "?sort=createdAt,asc"))))
                .containsExactly(cheap.toString(), middle.toString(), expensive.toString());
    }

    @Test
    void theTextFilterMatchesTheNameOrTheSkuIgnoringCase() {
        UUID lamp = product("FF-LAMP-1", "Desk Lamp", "1.00", "ACTIVE");
        UUID sku = product("LAMPSHADE-9", "Shade", "1.00", "ACTIVE");
        product("FF-CHAIR", "Chair", "1.00", "ACTIVE");
        product("FF-LAMP-OLD", "Old lamp", "1.00", "INACTIVE");

        JsonNode page = okPage(anonymous.get(LIST + "?q=%20lAmP%20&sort=name"));

        assertThat(ids(page)).containsExactly(lamp.toString(), sku.toString());
        assertThat(page.get("totalElements").asLong()).isEqualTo(2);
        assertThat(ids(okPage(anonymous.get(LIST + "?q=nothing-like-this")))).isEmpty();
    }

    @Test
    void wildcardsInTheTextFilterMatchOnlyThemselves() {
        UUID percent = product("FF-1", "100% cotton", "1.00", "ACTIVE");
        UUID underscore = product("FF_2", "Plain", "1.00", "ACTIVE");
        product("FF-3", "1000 cotton", "1.00", "ACTIVE");

        assertThat(ids(okPage(anonymous.get(LIST + "?q=100%25")))).containsExactly(percent.toString());
        assertThat(ids(okPage(anonymous.get(LIST + "?q=FF_")))).containsExactly(underscore.toString());
        assertThat(ids(okPage(anonymous.get(LIST + "?q=%25")))).containsExactly(percent.toString());
    }

    /** Allowlist (§6): unknown names, sort fields, values or repeated parameters are refused, never ignored. */
    @ParameterizedTest
    @ValueSource(strings = {"status=INACTIVE", "sort=status", "sort=unit_price", "sort=name,sideways", "size=0",
            "size=101", "page=-1", "page=x", "q=", "q=%20", "category=lamps"})
    void theListRefusesAParameterOutsideTheAllowlist(String query) {
        product("FF-1", "Lamp", "1.00", "ACTIVE");

        assertProblem(anonymous.get(LIST + "?" + query), 400, "VALIDATION_FAILED");
    }

    @Test
    void theListRefusesARepeatedOrOverlongTextFilter() {
        assertProblem(anonymous.get(LIST + "?q=a&q=b"), 400, "VALIDATION_FAILED");
        assertThat(anonymous.get(LIST + "?q=" + "a".repeat(100)).statusCode()).isEqualTo(200);
        assertProblem(anonymous.get(LIST + "?q=" + "a".repeat(101)), 400, "VALIDATION_FAILED");
    }

    @Test
    void aLoggedInCustomerSeesTheSameList() {
        UUID product = product("FF-1", "Lamp", "1.00", "ACTIVE");
        testData.createUser("customer@example.test", "CUSTOMER", "customer-test-password");

        try (ApiClient customer = new ApiClient(port).login("customer@example.test", "customer-test-password")) {
            assertThat(ids(okPage(customer.get(LIST)))).containsExactly(product.toString());
            assertThat(customer.get(LIST + "/" + product).statusCode()).isEqualTo(200);
        }
    }

    // ---- detail ----

    @Test
    void theDetailShowsAnActiveProductWithItsDescriptionAndNoInternalField() {
        UUID product = product("FF-1", "Lamp", "1299.9", "ACTIVE");
        jdbcClient.sql("UPDATE products SET description = 'A warm light' WHERE id = :id").param("id", product).update();
        stock(product, 5, 1);

        HttpResponse<String> response = anonymous.get(LIST + "/" + product);

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = JSON.readTree(response.body());
        assertThat(fieldNames(body)).isEqualTo(DETAIL_FIELDS);
        assertThat(body.get("id").asString()).isEqualTo(product.toString());
        assertThat(body.get("description").asString()).isEqualTo("A warm light");
        assertThat(body.get("unitPrice").isString()).isTrue();
        assertThat(body.get("unitPrice").asString()).isEqualTo("1299.90");
        assertThat(body.get("status").asString()).isEqualTo("ACTIVE");
    }

    @Test
    void aProductWithoutDescriptionHasANullDescription() {
        UUID product = product("FF-1", "Lamp", "1.00", "ACTIVE");

        JsonNode body = JSON.readTree(anonymous.get(LIST + "/" + product).body());

        assertThat(body.get("description").isNull()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"INACTIVE", "ARCHIVED"})
    void aProductCustomersDoNotSeeIsNotFound(String status) {
        UUID product = product("FF-1", "Hidden", "1.00", status);

        assertProblem(anonymous.get(LIST + "/" + product), 404, "PRODUCT_NOT_FOUND");
    }

    @Test
    void anUnknownProductIsNotFoundAndAnInvalidIdIsRefused() {
        assertProblem(anonymous.get(LIST + "/" + UUID.randomUUID()), 404, "PRODUCT_NOT_FOUND");
        assertProblem(anonymous.get(LIST + "/not-a-uuid"), 400, "VALIDATION_FAILED");
    }

    // ---- helpers ----

    private UUID product(String sku, String name, String unitPrice, String status) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO products (id, sku, name, unit_price, currency, status, created_at)
                        VALUES (:id, :sku, :name, :unitPrice, 'TRY', :status, clock_timestamp())
                        """)
                .param("id", id)
                .param("sku", sku)
                .param("name", name)
                .param("unitPrice", new BigDecimal(unitPrice))
                .param("status", status)
                .update();
        return id;
    }

    private void stock(UUID productId, long onHand, long reserved) {
        jdbcClient.sql("""
                        INSERT INTO inventory (product_id, on_hand_quantity, reserved_quantity)
                        VALUES (:productId, :onHand, :reserved)
                        """)
                .param("productId", productId)
                .param("onHand", onHand)
                .param("reserved", reserved)
                .update();
    }

    private void setStatus(UUID productId, String status) {
        jdbcClient.sql("UPDATE products SET status = :status WHERE id = :id")
                .param("status", status)
                .param("id", productId)
                .update();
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

    private static Set<String> fieldNames(JsonNode node) {
        return Set.copyOf(node.propertyNames());
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(JSON.readTree(response.body()).get("code").asString()).isEqualTo(code);
    }
}
