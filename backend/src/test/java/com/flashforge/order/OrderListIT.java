package com.flashforge.order;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.flashforge.payment.PaymentTestSupport;
import com.flashforge.paymentsimulator.PaymentSimulator.Scenario;
import com.flashforge.support.ApiClient;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code GET /orders} ({@code ApiSpecification.md} §4.9): the logged-in customer's own orders and nobody else's
 * (A-02, list part), with the pagination rules of §6.
 */
class OrderListIT extends PaymentTestSupport {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PATH = "/api/v1/orders";
    private static final String PASSWORD = "customer-test-password";

    @LocalServerPort
    private int port;

    private ApiClient customer;
    private UUID otherId;
    private PendingOrder confirmed;
    private PendingOrder failed;
    private PendingOrder pending;
    private PendingOrder foreign;

    /** Three orders of the customer, one in each status and one hour apart, and a newer one of somebody else. */
    @BeforeEach
    void setUpFixture() {
        UUID customerId = testData.createUser("customer@example.test", "CUSTOMER", PASSWORD);
        otherId = testData.createUser("other@example.test", "CUSTOMER", PASSWORD);
        customer = new ApiClient(port).login("customer@example.test", PASSWORD);
        UUID product = testData.createProductWithStock(STOCK);
        UUID campaign = testData.createActiveCampaign(product, UNIT_PRICE);
        confirmed = pendingOrder(customerId, product, campaign, 1, null);
        failed = pendingOrder(customerId, product, campaign, 2, null);
        simulator.overrideScenario(failed.attemptId(), Scenario.FAIL, "CARD_DECLINED");
        runRound(applicationDispatcher);
        pending = pendingOrder(customerId, product, campaign, 1, null);
        foreign = pendingOrder(otherId, product, campaign, 1, null);
        setCreatedAt(confirmed, "2026-12-20T11:00:00Z");
        setCreatedAt(failed, "2026-12-20T12:00:00Z");
        setCreatedAt(pending, "2026-12-20T13:00:00Z");
        setCreatedAt(foreign, "2026-12-20T14:00:00Z");
    }

    @AfterEach
    void closeClient() {
        customer.close();
    }

    @Test
    void showsTheCustomersOwnOrdersNewestFirst() {
        JsonNode page = okPage(customer.get(PATH));

        assertThat(ids(page)).containsExactly(pending.orderId(), failed.orderId(), confirmed.orderId());
        assertThat(page.get("totalElements").asLong()).isEqualTo(3);
        JsonNode order = page.get("items").get(1);
        assertThat(List.copyOf(order.propertyNames())).containsExactlyInAnyOrder("orderId", "orderNumber",
                "reservationId", "status", "totalAmount", "currency", "createdAt", "updatedAt");
        assertThat(order.get("orderNumber").asString()).startsWith("FF-");
        assertThat(order.get("reservationId").asString()).isEqualTo(failed.reservationId().toString());
        assertThat(order.get("status").asString()).isEqualTo("PAYMENT_FAILED");
        assertThat(order.get("totalAmount").asString()).isEqualTo("299.80");
        assertThat(order.get("currency").asString()).isEqualTo("TRY");
        assertThat(order.get("createdAt").asString()).isEqualTo("2026-12-20T12:00:00Z");
        // Every listed order can be opened.
        for (UUID orderId : ids(page)) {
            assertThat(customer.get(PATH + "/" + orderId).statusCode()).isEqualTo(200);
        }
    }

    @Test
    void filtersByStatusPagesAndSorts() {
        assertThat(ids(okPage(customer.get(PATH + "?status=CONFIRMED")))).containsExactly(confirmed.orderId());
        // The other customer's order is PENDING_PAYMENT too: neither listed nor counted.
        JsonNode waiting = okPage(customer.get(PATH + "?status=PENDING_PAYMENT"));
        assertThat(ids(waiting)).containsExactly(pending.orderId());
        assertThat(waiting.get("totalElements").asLong()).isEqualTo(1);
        JsonNode second = okPage(customer.get(PATH + "?size=2&page=1&sort=createdAt,asc"));
        assertThat(ids(second)).containsExactly(pending.orderId());
        assertThat(second.get("totalPages").asInt()).isEqualTo(2);
        // The trigger sets updated_at: the oldest order becomes the one that changed last.
        setCreatedAt(confirmed, "2026-12-20T11:00:00Z");
        assertThat(ids(okPage(customer.get(PATH + "?sort=updatedAt"))))
                .containsExactly(failed.orderId(), pending.orderId(), confirmed.orderId());
    }

    /** A-02, list part: each customer sees their own orders; one without orders gets an empty page. */
    @Test
    void a02NobodySeesTheOrdersOfAnotherCustomer() {
        testData.createUser("new@example.test", "CUSTOMER", PASSWORD);
        testData.createUser("admin@example.test", "ADMIN", PASSWORD);

        try (ApiClient other = new ApiClient(port).login("other@example.test", PASSWORD);
                ApiClient newcomer = new ApiClient(port).login("new@example.test", PASSWORD);
                ApiClient admin = new ApiClient(port).login("admin@example.test", PASSWORD)) {
            assertThat(ids(okPage(other.get(PATH)))).containsExactly(foreign.orderId());
            for (ApiClient withoutOrders : List.of(newcomer, admin)) {
                JsonNode page = okPage(withoutOrders.get(PATH));
                assertThat(page.get("items").isEmpty()).isTrue();
                assertThat(page.get("totalElements").asLong()).isZero();
            }
        }
        assertThat(ids(okPage(customer.get(PATH)))).doesNotContain(foreign.orderId());
    }

    /** {@code customerId} is not a filter here: asking for somebody else's orders is refused, not ignored. */
    @ParameterizedTest
    @ValueSource(strings = {"customerId=7b84b7a2-8f17-4d93-ae3c-9cf7a1d128d1", "reservationId=x", "status=PENDING",
            "status=confirmed", "status=", "sort=totalAmount", "sort=customerId", "size=0", "size=101", "page=-1",
            "createdFrom=2026-12-20T00:00:00Z"})
    void refusesParametersOutsideTheAllowlist(String query) {
        assertProblem(customer.get(PATH + "?" + query), 400, "VALIDATION_FAILED");
    }

    /** A-01 for this endpoint: a session is required. */
    @Test
    void needsASession() {
        try (ApiClient anonymous = new ApiClient(port)) {
            assertProblem(anonymous.get(PATH), 401, "AUTHENTICATION_REQUIRED");
        }
    }

    private void setCreatedAt(PendingOrder order, String createdAt) {
        jdbcClient.sql("UPDATE orders SET created_at = CAST(:createdAt AS timestamptz) WHERE id = :id")
                .param("createdAt", createdAt).param("id", order.orderId()).update();
    }

    private static JsonNode okPage(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static List<UUID> ids(JsonNode page) {
        List<UUID> ids = new ArrayList<>();
        page.get("items").forEach(item -> ids.add(UUID.fromString(item.get("orderId").asString())));
        return ids;
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(JSON.readTree(response.body()).get("code").asString()).isEqualTo(code);
    }
}
