package com.flashforge.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.flashforge.support.ApiClient;
import com.flashforge.support.InvariantAssertions.StockSnapshot;
import com.flashforge.support.PostgresIntegrationTest;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * INV-001 and INV-003 through the API, logged in for real: the Admin stock list ({@code GET /admin/inventory}) and
 * the Admin stock adjustment ({@code POST /admin/inventory/{productId}/adjustments}, {@code ApiSpecification.md}
 * §5.5). An adjustment changes {@code on_hand} once per key, never below {@code reserved}, and writes its audit entry
 * and {@code InventoryAdjusted} event in the same transaction; a refused one writes nothing.
 */
class AdminInventoryIT extends PostgresIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String LIST = "/api/v1/admin/inventory";
    private static final String ADMIN_PASSWORD = "admin-test-password";
    private static final String CUSTOMER_PASSWORD = "customer-test-password";
    private static final BigDecimal SALE_PRICE = new BigDecimal("99.90");

    @LocalServerPort
    private int port;

    private ApiClient admin;
    private ApiClient customer;
    private UUID adminId;
    private int reservationKeys;
    private final Map<UUID, UUID> campaignsByProduct = new HashMap<>();

    @BeforeEach
    void logIn() {
        adminId = testData.createUser("admin@example.test", "ADMIN", ADMIN_PASSWORD);
        testData.createUser("customer@example.test", "CUSTOMER", CUSTOMER_PASSWORD);
        admin = new ApiClient(port).login("admin@example.test", ADMIN_PASSWORD);
        customer = new ApiClient(port).login("customer@example.test", CUSTOMER_PASSWORD);
    }

    @AfterEach
    void closeClients() {
        admin.close();
        customer.close();
    }

    // ---- INV-001: the stock list ----

    /** {@code available = onHand - reserved}, with the product's SKU, name and status; the list's page fields. */
    @Test
    void theStockListShowsTheAvailableQuantityAndTheProduct() {
        UUID productId = productWithStock(10);
        reserve(productId, 3);

        JsonNode page = okPage(admin.get(LIST));

        assertThat(page.get("totalElements").asLong()).isEqualTo(1);
        assertThat(page.get("totalPages").asInt()).isEqualTo(1);
        assertThat(page.get("page").asInt()).isZero();
        assertThat(page.get("size").asInt()).isEqualTo(20);
        JsonNode item = page.get("items").get(0);
        assertThat(item.get("productId").asString()).isEqualTo(productId.toString());
        assertThat(item.get("sku").asString()).isEqualTo("SKU-" + productId);
        assertThat(item.get("name").asString()).isEqualTo("Test product " + productId);
        assertThat(item.get("productStatus").asString()).isEqualTo("ACTIVE");
        assertThat(item.get("onHand").asLong()).isEqualTo(10);
        assertThat(item.get("reserved").asLong()).isEqualTo(3);
        assertThat(item.get("available").asLong()).isEqualTo(7);
        assertThat(item.get("updatedAt").asString()).endsWith("Z");
        invariantAssertions.assertAllStateInvariants();
    }

    @Test
    void theStockListFiltersByProduct() {
        UUID first = productWithStock(1);
        productWithStock(2);

        JsonNode page = okPage(admin.get(LIST + "?productId=" + first));

        assertThat(productIds(page)).containsExactly(first.toString());
        assertThat(okPage(admin.get(LIST + "?productId=" + UUID.randomUUID())).get("totalElements").asLong()).isZero();
    }

    @Test
    void theStockListIsPagedAndSortedByAnAllowlistedField() {
        UUID low = productWithStock(1);
        UUID middle = productWithStock(5);
        UUID high = productWithStock(9);

        assertThat(productIds(okPage(admin.get(LIST + "?sort=available,asc"))))
                .containsExactly(low.toString(), middle.toString(), high.toString());
        assertThat(productIds(okPage(admin.get(LIST + "?sort=onHand,desc"))))
                .containsExactly(high.toString(), middle.toString(), low.toString());
        JsonNode first = okPage(admin.get(LIST + "?sort=available&size=2"));
        JsonNode second = okPage(admin.get(LIST + "?sort=available&size=2&page=1"));
        JsonNode beyond = okPage(admin.get(LIST + "?sort=available&size=2&page=5"));
        assertThat(productIds(first)).containsExactly(low.toString(), middle.toString());
        assertThat(productIds(second)).containsExactly(high.toString());
        assertThat(productIds(beyond)).isEmpty();
        for (JsonNode page : List.of(first, second, beyond)) {
            assertThat(page.get("totalElements").asLong()).isEqualTo(3);
            assertThat(page.get("totalPages").asInt()).isEqualTo(2);
            assertThat(page.get("size").asInt()).isEqualTo(2);
        }
        assertThat(second.get("page").asInt()).isEqualTo(1);
    }

    /** Allowlist (§6): unknown names, sort fields, values or repeated parameters are refused, never ignored. */
    @ParameterizedTest
    @ValueSource(strings = {"productId=42", "status=ACTIVE", "sort=name", "sort=on_hand_quantity",
            "sort=available,sideways", "size=101", "size=0", "page=-1", "page=x", "productId=",
            "sort=available;DELETE%20FROM%20inventory"})
    void theStockListRefusesAParameterOutsideTheAllowlist(String query) {
        productWithStock(1);

        assertProblem(admin.get(LIST + "?" + query), 400, "VALIDATION_FAILED");
        assertThat(count("inventory")).isEqualTo(1);
    }

    @Test
    void theStockListRefusesARepeatedFilter() {
        assertProblem(admin.get(LIST + "?productId=" + UUID.randomUUID() + "&productId=" + UUID.randomUUID()), 400,
                "VALIDATION_FAILED");
    }

    @Test
    void onlyAnAdminSeesTheStockList() {
        assertProblem(customer.get(LIST), 403, "ACCESS_DENIED");
        try (ApiClient anonymous = new ApiClient(port)) {
            assertProblem(anonymous.get(LIST), 401, "AUTHENTICATION_REQUIRED");
        }
    }

    // ---- INV-003: the stock adjustment ----

    /**
     * A positive delta: {@code 200} with the stock after it; one audit entry (actor, reason, delta and stock in the
     * metadata, correlation ID), one {@code InventoryAdjusted} event with exactly the catalog's payload, one
     * idempotency record of scope {@code ADJUST_INVENTORY} for the Admin.
     */
    @Test
    void aPositiveAdjustmentAddsStockWithItsAuditEntryAndEvent() {
        UUID productId = productWithStock(0);

        HttpResponse<String> response = adjust(productId, "key-1", "{\"delta\":25,\"reason\":\"Initial delivery\"}");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.headers().firstValue("Idempotent-Replayed")).isEmpty();
        JsonNode body = JSON.readTree(response.body());
        assertThat(body.get("productId").asString()).isEqualTo(productId.toString());
        assertThat(body.get("delta").asInt()).isEqualTo(25);
        assertThat(body.get("reason").asString()).isEqualTo("Initial delivery");
        assertThat(body.get("onHand").asLong()).isEqualTo(25);
        assertThat(body.get("reserved").asLong()).isZero();
        assertThat(body.get("available").asLong()).isEqualTo(25);
        assertThat(body.get("updatedAt").asString()).endsWith("Z");
        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(25, 0));

        Map<String, Object> audit = jdbcClient.sql("""
                        SELECT actor_user_id, action, entity_type, entity_id, reason, correlation_id,
                               metadata ->> 'delta' AS delta, metadata ->> 'previousOnHand' AS previous_on_hand,
                               metadata ->> 'onHand' AS on_hand, metadata ->> 'reserved' AS reserved
                          FROM audit_logs
                        """).query().singleRow();
        assertThat(audit).containsEntry("actor_user_id", adminId)
                .containsEntry("action", "INVENTORY_ADJUSTED")
                .containsEntry("entity_type", "INVENTORY")
                .containsEntry("entity_id", productId)
                .containsEntry("reason", "Initial delivery")
                .containsEntry("delta", "25")
                .containsEntry("previous_on_hand", "0")
                .containsEntry("on_hand", "25")
                .containsEntry("reserved", "0")
                .containsEntry("correlation_id", response.headers().firstValue("X-Correlation-ID").orElseThrow());

        Map<String, Object> event = jdbcClient.sql("""
                        SELECT aggregate_type, aggregate_id, event_type, schema_version, status, correlation_id,
                               CAST(payload AS text) AS payload
                          FROM outbox_events
                        """).query().singleRow();
        assertThat(event).containsEntry("aggregate_type", "INVENTORY")
                .containsEntry("aggregate_id", productId)
                .containsEntry("event_type", "InventoryAdjusted")
                .containsEntry("schema_version", 1)
                .containsEntry("correlation_id", audit.get("correlation_id"));
        JsonNode payload = JSON.readTree((String) event.get("payload"));
        assertThat(payload.propertyNames()).containsExactlyInAnyOrder("productId", "delta", "reason", "actorUserId");
        assertThat(payload.get("productId").asString()).isEqualTo(productId.toString());
        assertThat(payload.get("delta").asInt()).isEqualTo(25);
        assertThat(payload.get("reason").asString()).isEqualTo("Initial delivery");
        assertThat(payload.get("actorUserId").asString()).isEqualTo(adminId.toString());

        Map<String, Object> record = jdbcClient.sql("""
                        SELECT scope, principal_id, idempotency_key, response_status = 200 AS ok FROM idempotency_records
                        """).query().singleRow();
        assertThat(record).containsEntry("scope", "ADJUST_INVENTORY").containsEntry("principal_id", adminId)
                .containsEntry("idempotency_key", "key-1").containsEntry("ok", true);
        invariantAssertions.assertAllStateInvariants();
    }

    /** A negative delta may bring {@code on_hand} down to exactly {@code reserved}: available becomes 0. */
    @Test
    void aNegativeAdjustmentMayRemoveStockDownToTheReservedQuantity() {
        UUID productId = productWithStock(10);
        reserve(productId, 3);

        HttpResponse<String> response = adjust(productId, "key-1", "{\"delta\":-7,\"reason\":\"Damaged\"}");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode body = JSON.readTree(response.body());
        assertThat(body.get("onHand").asLong()).isEqualTo(3);
        assertThat(body.get("reserved").asLong()).isEqualTo(3);
        assertThat(body.get("available").asLong()).isZero();
        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(3, 3));
        assertThat(count("audit_logs WHERE action = 'INVENTORY_ADJUSTED'")).isEqualTo(1);
        assertThat(count("outbox_events WHERE event_type = 'InventoryAdjusted'")).isEqualTo(1);
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * One unit past the reserved quantity: {@code 409 INVENTORY_ADJUSTMENT_CONFLICT} and nothing written: no stock
     * change, no audit entry, no event, no idempotency record, so the same key may be used again afterwards.
     */
    @Test
    void anAdjustmentBelowTheReservedQuantityIsRefusedAndWritesNothing() {
        UUID productId = productWithStock(10);
        reserve(productId, 3);
        long eventsBefore = count("outbox_events");

        assertProblem(adjust(productId, "key-1", "{\"delta\":-8,\"reason\":\"Damaged\"}"), 409,
                "INVENTORY_ADJUSTMENT_CONFLICT");

        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(10, 3));
        assertNothingAdjusted();
        assertThat(count("outbox_events")).isEqualTo(eventsBefore);

        HttpResponse<String> retry = adjust(productId, "key-1", "{\"delta\":-7,\"reason\":\"Damaged\"}");
        assertThat(retry.statusCode()).as(retry.body()).isEqualTo(200);
        assertThat(retry.headers().firstValue("Idempotent-Replayed")).isEmpty();
        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(3, 3));
        invariantAssertions.assertAllStateInvariants();
    }

    @Test
    void anAdjustmentBelowZeroIsRefused() {
        UUID productId = productWithStock(2);

        assertProblem(adjust(productId, "key-1", "{\"delta\":-3,\"reason\":\"Count\"}"), 409,
                "INVENTORY_ADJUSTMENT_CONFLICT");

        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(2, 0));
        assertNothingAdjusted();
    }

    @Test
    void anUnknownProductIsNotFoundAndNothingIsWritten() {
        assertProblem(adjust(UUID.randomUUID(), "key-1", "{\"delta\":5,\"reason\":\"Delivery\"}"), 404,
                "PRODUCT_NOT_FOUND");

        assertNothingAdjusted();
    }

    /**
     * The same key with the same content replays the stored response ({@code Idempotent-Replayed: true}) and adjusts
     * nothing; field order, whitespace, surrounding blanks of the reason and ignored fields do not change the content.
     */
    @Test
    void theSameKeyAndContentReplayTheResponseAndAdjustOnce() {
        UUID productId = productWithStock(4);
        HttpResponse<String> first = adjust(productId, "key-1", "{\"delta\":6,\"reason\":\"Delivery\"}");
        assertThat(first.statusCode()).as(first.body()).isEqualTo(200);

        HttpResponse<String> replay = adjust(productId, "key-1", "{\"delta\":6,\"reason\":\"Delivery\"}");
        HttpResponse<String> reordered = adjust(productId, "key-1",
                "{ \"reason\" : \"  Delivery \",  \"actorUserId\":\"" + UUID.randomUUID() + "\", \"delta\" : 6 }");

        for (HttpResponse<String> response : List.of(replay, reordered)) {
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            assertThat(response.headers().firstValue("Idempotent-Replayed")).contains("true");
            assertThat(JSON.readTree(response.body())).isEqualTo(JSON.readTree(first.body()));
        }
        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(10, 0));
        assertThat(count("audit_logs")).isEqualTo(1);
        assertThat(count("outbox_events WHERE event_type = 'InventoryAdjusted'")).isEqualTo(1);
        assertThat(count("idempotency_records")).isEqualTo(1);
        invariantAssertions.assertAllStateInvariants();
    }

    /** The same key with other content (delta, reason or product) is {@code 409 IDEMPOTENCY_KEY_REUSED}. */
    @Test
    void theSameKeyWithOtherContentIsRefused() {
        UUID productId = productWithStock(4);
        UUID otherProduct = productWithStock(4);
        assertThat(adjust(productId, "key-1", "{\"delta\":6,\"reason\":\"Delivery\"}").statusCode()).isEqualTo(200);

        assertProblem(adjust(productId, "key-1", "{\"delta\":7,\"reason\":\"Delivery\"}"), 409,
                "IDEMPOTENCY_KEY_REUSED");
        assertProblem(adjust(productId, "key-1", "{\"delta\":6,\"reason\":\"Another delivery\"}"), 409,
                "IDEMPOTENCY_KEY_REUSED");
        assertProblem(adjust(otherProduct, "key-1", "{\"delta\":6,\"reason\":\"Delivery\"}"), 409,
                "IDEMPOTENCY_KEY_REUSED");

        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(10, 0));
        assertThat(invariantAssertions.stockOf(otherProduct)).isEqualTo(new StockSnapshot(4, 0));
        assertThat(count("audit_logs")).isEqualTo(1);
        invariantAssertions.assertAllStateInvariants();
    }

    /** The actor is the logged-in Admin; an actor in the body is ignored. Another Admin's keys are separate. */
    @Test
    void theActorIsTheLoggedInAdminAndKeysArePerAdmin() {
        UUID productId = productWithStock(0);
        UUID otherAdminId = testData.createUser("admin2@example.test", "ADMIN", ADMIN_PASSWORD);
        String body = "{\"delta\":1,\"reason\":\"Delivery\",\"actorUserId\":\"" + UUID.randomUUID() + "\"}";

        assertThat(adjust(productId, "key-1", body).statusCode()).isEqualTo(200);
        try (ApiClient otherAdmin = new ApiClient(port).login("admin2@example.test", ADMIN_PASSWORD)) {
            HttpResponse<String> response = otherAdmin.post(adjustmentPath(productId), body, "Idempotency-Key",
                    "key-1");
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            assertThat(response.headers().firstValue("Idempotent-Replayed")).isEmpty();
        }

        assertThat(jdbcClient.sql("SELECT actor_user_id FROM audit_logs ORDER BY created_at").query(UUID.class).list())
                .containsExactly(adminId, otherAdminId);
        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(2, 0));
        invariantAssertions.assertAllStateInvariants();
    }

    @Test
    void theIdempotencyKeyIsRequiredAndChecked() {
        UUID productId = productWithStock(1);
        String body = "{\"delta\":1,\"reason\":\"Delivery\"}";

        assertProblem(admin.post(adjustmentPath(productId), body), 400, "IDEMPOTENCY_KEY_MISSING");
        assertProblem(adjust(productId, "not a key!", body), 400, "IDEMPOTENCY_KEY_INVALID");
        assertProblem(adjust(productId, "k".repeat(256), body), 400, "IDEMPOTENCY_KEY_INVALID");

        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(1, 0));
        assertNothingAdjusted();
    }

    /** Body rules (§5.5): checked before the key is claimed, so nothing is written. */
    @ParameterizedTest
    @ValueSource(strings = {"{\"reason\":\"Delivery\"}", "{\"delta\":null,\"reason\":\"Delivery\"}",
            "{\"delta\":0,\"reason\":\"Delivery\"}", "{\"delta\":1.5,\"reason\":\"Delivery\"}",
            "{\"delta\":1.0,\"reason\":\"Delivery\"}", "{\"delta\":\"2\",\"reason\":\"Delivery\"}",
            "{\"delta\":true,\"reason\":\"Delivery\"}", "{\"delta\":3000000000,\"reason\":\"Delivery\"}",
            "{\"delta\":1}", "{\"delta\":1,\"reason\":null}", "{\"delta\":1,\"reason\":\"   \"}", "[]", "\"x\"",
            "{\"delta\":1,"})
    void anInvalidBodyIsRefusedAndWritesNothing(String body) {
        UUID productId = productWithStock(1);

        assertProblem(adjust(productId, "key-1", body), 400, "VALIDATION_FAILED");

        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(1, 0));
        assertNothingAdjusted();
    }

    @Test
    void theReasonMayHave500CharactersButNotMore() {
        UUID productId = productWithStock(1);

        assertProblem(adjust(productId, "key-1", "{\"delta\":1,\"reason\":\"" + "r".repeat(501) + "\"}"), 400,
                "VALIDATION_FAILED");
        HttpResponse<String> response = adjust(productId, "key-2", "{\"delta\":1,\"reason\":\"" + "r".repeat(500)
                + "\"}");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(jdbcClient.sql("SELECT length(reason) FROM audit_logs").query(Integer.class).single())
                .isEqualTo(500);
    }

    @Test
    void aProductIdThatIsNotAUuidIsRefused() {
        assertProblem(adjust("not-a-uuid", "key-1", "{\"delta\":1,\"reason\":\"Delivery\"}"), 400,
                "VALIDATION_FAILED");
    }

    /** {@code ADMIN} only, with the CSRF token; refused requests write nothing (SEC-002). */
    @Test
    void onlyAnAdminWithTheCsrfTokenMayAdjust() {
        UUID productId = productWithStock(1);
        String path = adjustmentPath(productId);
        String body = "{\"delta\":1,\"reason\":\"Delivery\"}";

        assertProblem(customer.post(path, body, "Idempotency-Key", "key-1"), 403, "ACCESS_DENIED");
        try (ApiClient anonymous = new ApiClient(port)) {
            anonymous.get("/api/v1/auth/csrf");
            assertProblem(anonymous.post(path, body, "Idempotency-Key", "key-1"), 401, "AUTHENTICATION_REQUIRED");
        }
        assertProblem(admin.postWithoutCsrf(path, body), 403, "CSRF_TOKEN_INVALID");

        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(1, 0));
        assertNothingAdjusted();
    }

    @Test
    void anAdjustmentShowsInTheStockList() {
        UUID productId = productWithStock(0);
        assertThat(adjust(productId, "key-1", "{\"delta\":12,\"reason\":\"Delivery\"}").statusCode()).isEqualTo(200);

        JsonNode item = okPage(admin.get(LIST)).get("items").get(0);

        assertThat(item.get("onHand").asLong()).isEqualTo(12);
        assertThat(item.get("available").asLong()).isEqualTo(12);
    }

    // ---- helpers ----

    /** A product with {@code onHand} units, in an active campaign so that the customer can reserve it. */
    private UUID productWithStock(long onHand) {
        UUID productId = testData.createProductWithStock(onHand);
        campaignsByProduct.put(productId, testData.createActiveCampaign(productId, SALE_PRICE));
        return productId;
    }

    /** A real reservation (T1) of {@code quantity} units by the customer. */
    private void reserve(UUID productId, int quantity) {
        UUID campaignId = campaignsByProduct.get(productId);
        HttpResponse<String> response = customer.post("/api/v1/reservations", "{\"campaignId\":\"" + campaignId
                + "\",\"items\":[{\"productId\":\"" + productId + "\",\"quantity\":" + quantity + "}]}",
                "Idempotency-Key", "reservation-" + (++reservationKeys));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
    }

    private HttpResponse<String> adjust(Object productId, String key, String body) {
        return admin.post(adjustmentPath(productId), body, "Idempotency-Key", key);
    }

    private static String adjustmentPath(Object productId) {
        return LIST + "/" + productId + "/adjustments";
    }

    private void assertNothingAdjusted() {
        assertThat(count("audit_logs")).isZero();
        assertThat(count("outbox_events WHERE event_type = 'InventoryAdjusted'")).isZero();
        assertThat(count("idempotency_records WHERE scope = 'ADJUST_INVENTORY'")).isZero();
    }

    private static JsonNode okPage(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static List<String> productIds(JsonNode page) {
        List<String> ids = new ArrayList<>();
        page.get("items").forEach(item -> ids.add(item.get("productId").asString()));
        return ids;
    }

    private long count(String tableAndCondition) {
        return jdbcClient.sql("SELECT count(*) FROM " + tableAndCondition).query(Long.class).single();
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.body()).contains("\"code\":\"" + code + "\"");
    }
}
