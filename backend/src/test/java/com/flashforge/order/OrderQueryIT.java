package com.flashforge.order;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.flashforge.support.ApiClient;
import com.flashforge.support.PostgresIntegrationTest;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * ORD-002: {@code GET /orders/{id}} ({@code ApiSpecification.md} §4.8) against a real PostgreSQL: the order with
 * its items and the current payment status (every value, {@code VOIDED} included), the ownership rule (A-02, order
 * part), the session requirement, and the reservation read after an order (L-09 second half: {@code orderId}).
 */
class OrderQueryIT extends PostgresIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PATH = "/api/v1/orders";
    private static final String RESERVATIONS = "/api/v1/reservations";
    private static final String PASSWORD = "customer-test-password";
    private static final BigDecimal SALE_PRICE = new BigDecimal("1199.90");

    @LocalServerPort
    private int port;

    private ApiClient customer;
    private UUID productId;
    private UUID campaignId;

    @BeforeEach
    void setUp() {
        testData.createUser("customer@example.test", "CUSTOMER", PASSWORD);
        customer = new ApiClient(port).login("customer@example.test", PASSWORD);
        productId = testData.createProductWithStock(10);
        campaignId = testData.createActiveCampaign(productId, SALE_PRICE);
    }

    @AfterEach
    void closeClient() {
        customer.close();
    }

    /**
     * The owner reads the order: {@code 200}, the fields of the creation response (same values) and the items
     * with their price snapshot and line total; {@code paymentStatus} {@code PENDING} (nothing processes the
     * attempt before PAY-002).
     */
    @Test
    void theOwnerReadsTheOrderWithItsItemsAndPaymentStatus() {
        UUID reservationId = reserve("reservation-1", 3);
        HttpResponse<String> created = order("key-1", reservationId);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        JsonNode creation = JSON.readTree(created.body());
        String orderId = creation.get("orderId").asString();

        HttpResponse<String> read = customer.get(PATH + "/" + orderId);

        assertThat(read.statusCode()).as(read.body()).isEqualTo(200);
        assertThat(read.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/json"));
        JsonNode json = JSON.readTree(read.body());
        assertThat(List.copyOf(json.propertyNames())).containsExactlyInAnyOrder("orderId", "orderNumber",
                "reservationId", "status", "paymentStatus", "totalAmount", "currency", "items");
        for (String field : List.of("orderId", "orderNumber", "reservationId", "status", "paymentStatus",
                "totalAmount", "currency")) {
            assertThat(json.get(field)).as(field).isEqualTo(creation.get(field));
        }
        assertThat(json.get("status").asString()).isEqualTo("PENDING_PAYMENT");
        assertThat(json.get("paymentStatus").asString()).isEqualTo("PENDING");
        assertThat(json.get("totalAmount").asString()).isEqualTo("3599.70");
        assertThat(json.get("items").size()).isEqualTo(1);
        JsonNode item = json.get("items").get(0);
        assertThat(List.copyOf(item.propertyNames())).containsExactlyInAnyOrder("productId", "quantity",
                "unitPrice", "lineTotal");
        assertThat(item.get("productId").asString()).isEqualTo(productId.toString());
        assertThat(item.get("quantity").asInt()).isEqualTo(3);
        assertThat(item.get("unitPrice").isString()).isTrue();
        assertThat(item.get("unitPrice").asString()).isEqualTo("1199.90");
        assertThat(item.get("lineTotal").asString()).isEqualTo("3599.70");
    }

    /**
     * {@code paymentStatus} is the attempt's current status, with the order status that goes with it (§6.0):
     * {@code UNKNOWN} keeps the order {@code PENDING_PAYMENT}; {@code VOIDED}, like {@code FAILED}, comes with
     * {@code PAYMENT_FAILED}. The states are set directly, as the payment transitions (PAY-002) would leave them.
     */
    @ParameterizedTest
    @CsvSource({
            "UNKNOWN, PENDING_PAYMENT, PAYMENT_PENDING",
            "SUCCEEDED, CONFIRMED, CONFIRMED",
            "FAILED, PAYMENT_FAILED, RELEASED",
            "VOIDED, PAYMENT_FAILED, RELEASED"})
    void thePaymentStatusIsTheCurrentStatusOfTheAttempt(String attemptStatus, String orderStatus,
            String reservationStatus) {
        UUID reservationId = reserve("reservation-1", 1);
        UUID orderId = UUID.fromString(JSON.readTree(order("key-1", reservationId).body()).get("orderId").asString());
        jdbcClient.sql("""
                        UPDATE payment_attempts
                           SET status = :status, authorization_started_at = clock_timestamp(), authorize_request_count = 1,
                               failure_code = CASE WHEN :status = 'FAILED' THEN 'CARD_DECLINED' END,
                               next_reconcile_at = CASE WHEN :status = 'UNKNOWN' THEN clock_timestamp() END,
                               reconcile_deadline_at = CASE WHEN :status = 'UNKNOWN'
                                                            THEN clock_timestamp() + interval '15 minutes' END
                         WHERE order_id = :orderId
                        """).param("status", attemptStatus).param("orderId", orderId).update();
        jdbcClient.sql("UPDATE orders SET status = :status WHERE id = :id").param("status", orderStatus)
                .param("id", orderId).update();
        jdbcClient.sql("UPDATE reservations SET status = :status WHERE id = :id").param("status", reservationStatus)
                .param("id", reservationId).update();
        invariantAssertions.assertReservationOrderAndPaymentStatesAgree();

        JsonNode json = JSON.readTree(customer.get(PATH + "/" + orderId).body());

        assertThat(json.get("paymentStatus").asString()).isEqualTo(attemptStatus);
        assertThat(json.get("status").asString()).isEqualTo(orderStatus);
    }

    /**
     * A-02, order part: customer B reading customer A's order gets {@code 404 ORDER_NOT_FOUND}, the same answer as
     * for an order that does not exist; so does an admin on this customer endpoint.
     */
    @Test
    void a02AnotherCustomersOrderIsNotFound() {
        String orderId = JSON.readTree(order("key-a02", reserve("reservation-1", 1)).body()).get("orderId")
                .asString();
        testData.createUser("other@example.test", "CUSTOMER", PASSWORD);
        testData.createUser("admin@example.test", "ADMIN", PASSWORD);

        try (ApiClient other = new ApiClient(port).login("other@example.test", PASSWORD);
                ApiClient admin = new ApiClient(port).login("admin@example.test", PASSWORD)) {
            HttpResponse<String> foreign = other.get(PATH + "/" + orderId);
            HttpResponse<String> unknown = other.get(PATH + "/" + UUID.randomUUID());

            assertProblem(foreign, 404, "ORDER_NOT_FOUND");
            assertProblem(unknown, 404, "ORDER_NOT_FOUND");
            assertThat(foreign.body()).doesNotContain("customer@example.test", "FF-");
            assertProblem(admin.get(PATH + "/" + orderId), 404, "ORDER_NOT_FOUND");
        }
        assertThat(customer.get(PATH + "/" + orderId).statusCode()).isEqualTo(200);
    }

    @Test
    void anUnknownOrderIsNotFound() {
        assertProblem(customer.get(PATH + "/" + UUID.randomUUID()), 404, "ORDER_NOT_FOUND");
    }

    @Test
    void anIdThatIsNotAUuidIsAValidationError() {
        assertProblem(customer.get(PATH + "/not-a-uuid"), 400, "VALIDATION_FAILED");
    }

    /** A-01 for this endpoint: a session is required. */
    @Test
    void needsASession() {
        String orderId = JSON.readTree(order("key-session", reserve("reservation-1", 1)).body()).get("orderId")
                .asString();

        try (ApiClient anonymous = new ApiClient(port)) {
            assertProblem(anonymous.get(PATH + "/" + orderId), 401, "AUTHENTICATION_REQUIRED");
        }
    }

    /**
     * L-09: {@code GET /reservations/{id}} shows {@code orderId: null} before the order and the order's ID after
     * it, with the status {@code PAYMENT_PENDING}. A replay of the reservation request still returns the stored
     * creation response ({@code ACTIVE}, {@code orderId: null}).
     */
    @Test
    void l09TheReservationShowsItsOrderOnceItExists() {
        UUID reservationId = reserve("reservation-l09", 1);
        JsonNode before = JSON.readTree(customer.get(RESERVATIONS + "/" + reservationId).body());
        assertThat(before.get("orderId").isNull()).isTrue();
        assertThat(before.get("status").asString()).isEqualTo("ACTIVE");

        String orderId = JSON.readTree(order("key-l09", reservationId).body()).get("orderId").asString();

        HttpResponse<String> after = customer.get(RESERVATIONS + "/" + reservationId);
        assertThat(after.statusCode()).isEqualTo(200);
        JsonNode json = JSON.readTree(after.body());
        assertThat(json.get("orderId").asString()).isEqualTo(orderId);
        assertThat(json.get("status").asString()).isEqualTo("PAYMENT_PENDING");

        JsonNode replayed = JSON.readTree(reservationRequest("reservation-l09", 1).body());
        assertThat(replayed.get("orderId").isNull()).isTrue();
        assertThat(replayed.get("status").asString()).isEqualTo("ACTIVE");
    }

    private UUID reserve(String key, int quantity) {
        HttpResponse<String> response = reservationRequest(key, quantity);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return UUID.fromString(JSON.readTree(response.body()).get("reservationId").asString());
    }

    private HttpResponse<String> reservationRequest(String key, int quantity) {
        return customer.post(RESERVATIONS, "{\"campaignId\":\"" + campaignId + "\",\"items\":[{\"productId\":\""
                + productId + "\",\"quantity\":" + quantity + "}]}", "Idempotency-Key", key);
    }

    private HttpResponse<String> order(String key, UUID reservationId) {
        return customer.post(PATH, "{\"reservationId\":\"" + reservationId + "\"}", "Idempotency-Key", key);
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.body()).contains("\"code\":\"" + code + "\"");
    }
}
