package com.flashforge.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import com.flashforge.reservation.application.ReservationExpiryWorker;
import com.flashforge.support.ApiClient;
import com.flashforge.support.PostgresIntegrationTest;
import com.flashforge.support.WorkerThread;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * RES-002: {@code GET /reservations/{id}} ({@code ApiSpecification.md} §4.6) against a real PostgreSQL: the body
 * of the creation response with the current status (L-09 first half: {@code orderId} is {@code null} before any
 * order), the price snapshot (the {@code GET} part of C-13), the ownership rule (A-02, reservation part: someone
 * else's reservation is {@code 404}, like an unknown one) and the session requirement.
 */
class ReservationQueryIT extends PostgresIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PATH = "/api/v1/reservations";
    private static final String PASSWORD = "customer-test-password";
    private static final BigDecimal SALE_PRICE = new BigDecimal("149.90");

    @LocalServerPort
    private int port;

    @Autowired
    private ReservationExpiryWorker expiryWorker;

    @Autowired
    @Qualifier("workerTaskScheduler")
    private ThreadPoolTaskScheduler workerTaskScheduler;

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
     * L-09, first half: before any order the reservation has {@code orderId: null}. The body is the creation
     * response, field for field.
     */
    @Test
    void l09TheOwnerReadsTheReservationWithTheCreationBody() {
        HttpResponse<String> created = reserve("key-l09", 2);
        UUID reservationId = reservationId(created);

        HttpResponse<String> read = customer.get(PATH + "/" + reservationId);

        assertThat(read.statusCode()).as(read.body()).isEqualTo(200);
        assertThat(read.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/json"));
        assertThat(JSON.readTree(read.body())).isEqualTo(JSON.readTree(created.body()));
        JsonNode json = JSON.readTree(read.body());
        assertThat(json.get("reservationId").asString()).isEqualTo(reservationId.toString());
        assertThat(json.get("campaignId").asString()).isEqualTo(campaignId.toString());
        assertThat(json.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(json.has("orderId")).isTrue();
        assertThat(json.get("orderId").isNull()).isTrue();
        assertThat(json.get("expiresAt").asString()).endsWith("Z");
        JsonNode item = json.get("items").get(0);
        assertThat(json.get("items").size()).isEqualTo(1);
        assertThat(item.get("productId").asString()).isEqualTo(productId.toString());
        assertThat(item.get("quantity").asInt()).isEqualTo(2);
        assertThat(item.get("unitPrice").isString()).isTrue();
        assertThat(item.get("unitPrice").asString()).isEqualTo("149.90");
        assertThat(item.get("currency").asString()).isEqualTo("TRY");
    }

    /**
     * C-13, {@code GET} part: after the campaign price (and the product price) change, the reservation still shows
     * the sale price of reservation time.
     */
    @Test
    void c13TheResponseKeepsThePriceSnapshot() {
        UUID reservationId = reservationId(reserve("key-c13", 1));

        jdbcClient.sql("UPDATE campaign_products SET sale_price = 120.00 WHERE campaign_id = :c AND product_id = :p")
                .param("c", campaignId).param("p", productId).update();
        jdbcClient.sql("UPDATE products SET unit_price = 150.00 WHERE id = :p").param("p", productId).update();

        HttpResponse<String> read = customer.get(PATH + "/" + reservationId);
        assertThat(read.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(read.body()).get("items").get(0).get("unitPrice").asString()).isEqualTo("149.90");
    }

    /** The status is read now, not taken from the creation response: after T3 the reservation reads EXPIRED. */
    @Test
    void theResponseShowsTheCurrentStatus() {
        UUID reservationId = reservationId(reserve("key-status", 1));
        jdbcClient.sql("UPDATE reservations SET expires_at = clock_timestamp() - interval '1 second' WHERE id = :id")
                .param("id", reservationId).update();
        Instant expiresAt = jdbcClient.sql("SELECT expires_at FROM reservations WHERE id = :id")
                .param("id", reservationId).query(OffsetDateTime.class).single().toInstant();

        assertThat(WorkerThread.call(workerTaskScheduler, expiryWorker::runOnce)).isEqualTo(1);

        JsonNode json = JSON.readTree(customer.get(PATH + "/" + reservationId).body());
        assertThat(json.get("status").asString()).isEqualTo("EXPIRED");
        assertThat(json.get("orderId").isNull()).isTrue();
        assertThat(Instant.parse(json.get("expiresAt").asString())).isEqualTo(expiresAt);
        assertThat(json.get("items").get(0).get("quantity").asInt()).isEqualTo(1);
    }

    /**
     * A-02, reservation part: customer B reading customer A's reservation gets {@code 404 RESERVATION_NOT_FOUND},
     * the same answer as for a reservation that does not exist; so does an admin on this customer endpoint. The
     * reservation is not changed.
     */
    @Test
    void a02AnotherCustomersReservationIsNotFound() {
        UUID reservationId = reservationId(reserve("key-a02", 1));
        testData.createUser("other@example.test", "CUSTOMER", PASSWORD);
        testData.createUser("admin@example.test", "ADMIN", PASSWORD);

        try (ApiClient other = new ApiClient(port).login("other@example.test", PASSWORD);
                ApiClient admin = new ApiClient(port).login("admin@example.test", PASSWORD)) {
            HttpResponse<String> foreign = other.get(PATH + "/" + reservationId);
            HttpResponse<String> unknown = other.get(PATH + "/" + UUID.randomUUID());

            assertProblem(foreign, 404, "RESERVATION_NOT_FOUND");
            assertProblem(unknown, 404, "RESERVATION_NOT_FOUND");
            assertThat(foreign.body()).doesNotContain("customer@example.test");
            assertProblem(admin.get(PATH + "/" + reservationId), 404, "RESERVATION_NOT_FOUND");
        }
        assertThat(customer.get(PATH + "/" + reservationId).statusCode()).isEqualTo(200);
    }

    @Test
    void anUnknownReservationIsNotFound() {
        assertProblem(customer.get(PATH + "/" + UUID.randomUUID()), 404, "RESERVATION_NOT_FOUND");
    }

    /** Assumption (ApiSpecification.md §4.6): an ID that is not a UUID is a validation error, as on other paths. */
    @Test
    void anIdThatIsNotAUuidIsAValidationError() {
        assertProblem(customer.get(PATH + "/not-a-uuid"), 400, "VALIDATION_FAILED");
    }

    /** A-01 for this endpoint: a session is required. */
    @Test
    void needsASession() {
        UUID reservationId = reservationId(reserve("key-session", 1));

        try (ApiClient anonymous = new ApiClient(port)) {
            assertProblem(anonymous.get(PATH + "/" + reservationId), 401, "AUTHENTICATION_REQUIRED");
        }
    }

    private HttpResponse<String> reserve(String key, int quantity) {
        return customer.post(PATH, "{\"campaignId\":\"" + campaignId + "\",\"items\":[{\"productId\":\"" + productId
                + "\",\"quantity\":" + quantity + "}]}", "Idempotency-Key", key);
    }

    private static UUID reservationId(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return UUID.fromString(JSON.readTree(response.body()).get("reservationId").asString());
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.body()).contains("\"code\":\"" + code + "\"");
    }
}
