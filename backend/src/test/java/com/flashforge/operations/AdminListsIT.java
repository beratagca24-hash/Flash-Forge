package com.flashforge.operations;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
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
 * OPS-001 through the API, logged in for real: the Admin lists of reservations, orders, payment attempts and outbox
 * events ({@code ApiSpecification.md} §5.5, §6), with allowlisted filters, sort fields and offset pagination. The fixture
 * holds one reservation in each of {@code ACTIVE}, {@code PAYMENT_PENDING}, {@code CONFIRMED} and {@code RELEASED},
 * made by real transitions (T2's fixture, then T4 and T5 through the dispatcher), with fixed creation times.
 */
class AdminListsIT extends PaymentTestSupport {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String RESERVATIONS = "/api/v1/admin/reservations";
    private static final String ORDERS = "/api/v1/admin/orders";
    private static final String PAYMENTS = "/api/v1/admin/payments";
    private static final String INVENTORY = "/api/v1/admin/inventory";
    private static final String EVENTS = "/api/v1/admin/events";
    private static final String PASSWORD = "admin-test-password";

    @LocalServerPort
    private int port;

    private ApiClient admin;
    private UUID productA;
    private UUID productB;
    private UUID campaignA;
    private UUID campaignB;
    private UUID activeReservation;
    private UUID activeCustomer;
    private PendingOrder confirmed;
    private PendingOrder failed;
    private PendingOrder pending;

    @BeforeEach
    void setUpFixture() {
        testData.createUser("admin@example.test", "ADMIN", PASSWORD);
        admin = new ApiClient(port).login("admin@example.test", PASSWORD);

        productA = testData.createProductWithStock(STOCK);
        campaignA = testData.createActiveCampaign(productA, UNIT_PRICE);
        productB = testData.createProductWithStock(STOCK);
        campaignB = testData.createActiveCampaign(productB, UNIT_PRICE);

        confirmed = pendingOrder(productA, campaignA, 1, null);
        failed = pendingOrder(productA, campaignA, 2, null);
        simulator.overrideScenario(failed.attemptId(), Scenario.FAIL, "CARD_DECLINED");
        runRound(applicationDispatcher);
        assertThat(attemptStatus(confirmed.attemptId())).isEqualTo("SUCCEEDED");
        assertThat(attemptStatus(failed.attemptId())).isEqualTo("FAILED");
        pending = pendingOrder(productB, campaignB, 1, null);
        activeCustomer = testData.createUser();
        activeReservation = activeReservation(activeCustomer, productB, campaignB, 3);

        // Creation times one hour apart: active < confirmed < failed < pending.
        setCreatedAt("reservations", activeReservation, "2026-12-20T10:00:00Z");
        setCreatedAt("reservations", confirmed.reservationId(), "2026-12-20T11:00:00Z");
        setCreatedAt("reservations", failed.reservationId(), "2026-12-20T12:00:00Z");
        setCreatedAt("reservations", pending.reservationId(), "2026-12-20T13:00:00Z");
        setCreatedAt("orders", confirmed.orderId(), "2026-12-20T11:00:00Z");
        setCreatedAt("orders", failed.orderId(), "2026-12-20T12:00:00Z");
        setCreatedAt("orders", pending.orderId(), "2026-12-20T13:00:00Z");
        setCreatedAt("payment_attempts", confirmed.attemptId(), "2026-12-20T11:00:00Z");
        setCreatedAt("payment_attempts", failed.attemptId(), "2026-12-20T12:00:00Z");
        setCreatedAt("payment_attempts", pending.attemptId(), "2026-12-20T13:00:00Z");
    }

    @AfterEach
    void closeClient() {
        admin.close();
    }

    // ---- GET /admin/reservations ----

    /** Every customer's reservations, newest first by default, with the item and the price snapshot. */
    @Test
    void theReservationListShowsEveryReservationNewestFirst() {
        JsonNode page = okPage(admin.get(RESERVATIONS));

        assertThat(ids(page, "reservationId")).containsExactly(id(pending.reservationId()),
                id(failed.reservationId()), id(confirmed.reservationId()), id(activeReservation));
        assertThat(page.get("totalElements").asLong()).isEqualTo(4);
        assertThat(page.get("totalPages").asInt()).isEqualTo(1);
        JsonNode active = page.get("items").get(3);
        assertThat(active.get("customerId").asString()).isEqualTo(id(activeCustomer));
        assertThat(active.get("campaignId").asString()).isEqualTo(id(campaignB));
        assertThat(active.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(active.get("productId").asString()).isEqualTo(id(productB));
        assertThat(active.get("quantity").asInt()).isEqualTo(3);
        assertThat(active.get("unitPrice").asString()).isEqualTo("149.90");
        assertThat(active.get("currency").asString()).isEqualTo("TRY");
        assertThat(active.get("createdAt").asString()).isEqualTo("2026-12-20T10:00:00Z");
        assertThat(active.get("expiresAt").asString()).endsWith("Z");
        assertThat(active.get("updatedAt").asString()).endsWith("Z");
        assertThat(statuses(page)).containsExactly("PAYMENT_PENDING", "RELEASED", "CONFIRMED", "ACTIVE");
        invariantAssertions.assertAllStateInvariants();
    }

    @Test
    void theReservationListFiltersByStatusEntityIdsAndCreationTime() {
        assertThat(ids(okPage(admin.get(RESERVATIONS + "?status=CONFIRMED")), "reservationId"))
                .containsExactly(id(confirmed.reservationId()));
        assertThat(ids(okPage(admin.get(RESERVATIONS + "?customerId=" + activeCustomer)), "reservationId"))
                .containsExactly(id(activeReservation));
        assertThat(ids(okPage(admin.get(RESERVATIONS + "?campaignId=" + campaignB)), "reservationId"))
                .containsExactly(id(pending.reservationId()), id(activeReservation));
        assertThat(ids(okPage(admin.get(RESERVATIONS + "?productId=" + productA + "&sort=createdAt,asc")),
                "reservationId")).containsExactly(id(confirmed.reservationId()), id(failed.reservationId()));
        // [from, to): 11:00 is included, 13:00 is not.
        assertThat(ids(okPage(admin.get(RESERVATIONS
                + "?createdFrom=2026-12-20T11:00:00Z&createdTo=2026-12-20T13:00:00Z")), "reservationId"))
                .containsExactly(id(failed.reservationId()), id(confirmed.reservationId()));
        assertThat(ids(okPage(admin.get(RESERVATIONS + "?createdFrom=2026-12-20T12:30:00Z&status=PAYMENT_PENDING"
                + "&productId=" + productB)), "reservationId")).containsExactly(id(pending.reservationId()));
        JsonNode none = okPage(admin.get(RESERVATIONS + "?status=EXPIRED"));
        assertThat(none.get("items").isEmpty()).isTrue();
        assertThat(none.get("totalElements").asLong()).isZero();
        assertThat(none.get("totalPages").asInt()).isZero();
    }

    @Test
    void theReservationListIsPagedAndSortable() {
        JsonNode first = okPage(admin.get(RESERVATIONS + "?size=3&sort=createdAt,asc"));
        JsonNode second = okPage(admin.get(RESERVATIONS + "?size=3&page=1&sort=createdAt,asc"));

        assertThat(ids(first, "reservationId")).containsExactly(id(activeReservation), id(confirmed.reservationId()),
                id(failed.reservationId()));
        assertThat(ids(second, "reservationId")).containsExactly(id(pending.reservationId()));
        assertThat(first.get("totalElements").asLong()).isEqualTo(4);
        assertThat(first.get("totalPages").asInt()).isEqualTo(2);
        assertThat(second.get("page").asInt()).isEqualTo(1);
        assertThat(okPage(admin.get(RESERVATIONS + "?sort=expiresAt,desc")).get("items")).hasSize(4);
        assertThat(okPage(admin.get(RESERVATIONS + "?sort=updatedAt")).get("items")).hasSize(4);
    }

    @ParameterizedTest
    @ValueSource(strings = {"status=FOO", "status=active", "customerId=42", "campaignId=x", "productId=",
            "createdFrom=yesterday", "createdTo=2026-12-20", "createdFrom=2026-12-21T00:00:00Z&createdTo=2026-12-20T00:00:00Z",
            "sort=created_at", "sort=customerId", "sort=createdAt,random", "size=101", "page=-1", "orderId=" + "x",
            "status=ACTIVE&status=EXPIRED", "q=abc"})
    void theReservationListRefusesParametersOutsideTheAllowlist(String query) {
        assertProblem(admin.get(RESERVATIONS + "?" + query), 400, "VALIDATION_FAILED");
    }

    // ---- GET /admin/orders ----

    @Test
    void theOrderListShowsEveryOrderNewestFirst() {
        JsonNode page = okPage(admin.get(ORDERS));

        assertThat(ids(page, "orderId")).containsExactly(id(pending.orderId()), id(failed.orderId()),
                id(confirmed.orderId()));
        assertThat(statuses(page)).containsExactly("PENDING_PAYMENT", "PAYMENT_FAILED", "CONFIRMED");
        JsonNode order = page.get("items").get(1);
        assertThat(order.get("orderNumber").asString()).startsWith("FF-");
        assertThat(order.get("reservationId").asString()).isEqualTo(id(failed.reservationId()));
        assertThat(order.get("customerId").asString()).isNotBlank();
        assertThat(order.get("totalAmount").asString()).isEqualTo("299.80");
        assertThat(order.get("currency").asString()).isEqualTo("TRY");
        assertThat(order.get("createdAt").asString()).isEqualTo("2026-12-20T12:00:00Z");
        assertThat(order.get("updatedAt").asString()).endsWith("Z");
        assertThat(page.get("totalElements").asLong()).isEqualTo(3);
        invariantAssertions.assertAllStateInvariants();
    }

    @Test
    void theOrderListFiltersAndPages() {
        UUID failedCustomer = jdbcClient.sql("SELECT customer_id FROM orders WHERE id = :id")
                .param("id", failed.orderId()).query(UUID.class).single();

        assertThat(ids(okPage(admin.get(ORDERS + "?status=CONFIRMED")), "orderId"))
                .containsExactly(id(confirmed.orderId()));
        assertThat(ids(okPage(admin.get(ORDERS + "?reservationId=" + pending.reservationId())), "orderId"))
                .containsExactly(id(pending.orderId()));
        assertThat(ids(okPage(admin.get(ORDERS + "?customerId=" + failedCustomer)), "orderId"))
                .containsExactly(id(failed.orderId()));
        assertThat(ids(okPage(admin.get(ORDERS + "?createdTo=2026-12-20T12:00:00Z")), "orderId"))
                .containsExactly(id(confirmed.orderId()));
        JsonNode second = okPage(admin.get(ORDERS + "?size=2&page=1&sort=createdAt,asc"));
        assertThat(ids(second, "orderId")).containsExactly(id(pending.orderId()));
        assertThat(second.get("totalPages").asInt()).isEqualTo(2);
        assertThat(okPage(admin.get(ORDERS + "?status=PAYMENT_FAILED&reservationId=" + confirmed.reservationId()))
                .get("totalElements").asLong()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"status=CANCELLED", "status=PENDING", "reservationId=1", "productId=" + "x",
            "sort=totalAmount", "sort=expiresAt", "size=abc", "orderNumber=FF-2026-000001"})
    void theOrderListRefusesParametersOutsideTheAllowlist(String query) {
        assertProblem(admin.get(ORDERS + "?" + query), 400, "VALIDATION_FAILED");
    }

    // ---- GET /admin/payments ----

    /** {@code SUCCEEDED}, {@code FAILED} (with its code) and {@code PENDING} attempts; no lease fields. */
    @Test
    void thePaymentListShowsEveryAttemptNewestFirst() {
        JsonNode page = okPage(admin.get(PAYMENTS));

        assertThat(ids(page, "paymentAttemptId")).containsExactly(id(pending.attemptId()), id(failed.attemptId()),
                id(confirmed.attemptId()));
        assertThat(statuses(page)).containsExactly("PENDING", "FAILED", "SUCCEEDED");
        JsonNode failedAttempt = page.get("items").get(1);
        assertThat(failedAttempt.get("orderId").asString()).isEqualTo(id(failed.orderId()));
        assertThat(failedAttempt.get("attemptNumber").asInt()).isEqualTo(1);
        assertThat(failedAttempt.get("provider").asString()).isEqualTo("SIMULATED");
        assertThat(failedAttempt.get("amount").asString()).isEqualTo("299.80");
        assertThat(failedAttempt.get("currency").asString()).isEqualTo("TRY");
        assertThat(failedAttempt.get("failureCode").asString()).isEqualTo("CARD_DECLINED");
        assertThat(failedAttempt.get("authorizationStartedAt").asString()).endsWith("Z");
        assertThat(failedAttempt.get("authorizeRequestCount").asInt()).isEqualTo(1);
        assertThat(failedAttempt.get("reconcileAttempts").asInt()).isZero();
        assertThat(failedAttempt.get("nextReconcileAt").isNull()).isTrue();
        assertThat(failedAttempt.get("reconcileDeadlineAt").isNull()).isTrue();
        assertThat(failedAttempt.get("lastReconcileError").isNull()).isTrue();
        assertThat(failedAttempt.get("createdAt").asString()).isEqualTo("2026-12-20T12:00:00Z");
        assertThat(failedAttempt.has("lockedBy")).isFalse();
        JsonNode pendingAttempt = page.get("items").get(0);
        assertThat(pendingAttempt.get("failureCode").isNull()).isTrue();
        assertThat(pendingAttempt.get("authorizationStartedAt").isNull()).isTrue();
        assertThat(pendingAttempt.get("authorizeRequestCount").asInt()).isZero();
        invariantAssertions.assertAllStateInvariants();
    }

    @Test
    void thePaymentListFiltersByStatusOrderAndCreationTime() {
        assertThat(ids(okPage(admin.get(PAYMENTS + "?status=FAILED")), "paymentAttemptId"))
                .containsExactly(id(failed.attemptId()));
        assertThat(ids(okPage(admin.get(PAYMENTS + "?status=SUCCEEDED")), "paymentAttemptId"))
                .containsExactly(id(confirmed.attemptId()));
        assertThat(okPage(admin.get(PAYMENTS + "?status=UNKNOWN")).get("totalElements").asLong()).isZero();
        assertThat(ids(okPage(admin.get(PAYMENTS + "?orderId=" + pending.orderId())), "paymentAttemptId"))
                .containsExactly(id(pending.attemptId()));
        assertThat(ids(okPage(admin.get(PAYMENTS + "?createdFrom=2026-12-20T12:00:00Z&sort=createdAt,asc")),
                "paymentAttemptId")).containsExactly(id(failed.attemptId()), id(pending.attemptId()));
        JsonNode first = okPage(admin.get(PAYMENTS + "?size=1&sort=updatedAt,desc"));
        assertThat(first.get("items")).hasSize(1);
        assertThat(first.get("totalPages").asInt()).isEqualTo(3);
    }

    /** {@code overdue} (OPS-005) has one value, {@code true}; anything else is refused, never silently ignored. */
    @ParameterizedTest
    @ValueSource(strings = {"overdue=false", "overdue=TRUE", "overdue=1", "overdue=true&overdue=true",
            "status=VOID", "status=succeeded", "orderId=abc", "sort=amount", "sort=reconcileDeadlineAt",
            "page=1.5", "createdFrom=2026-12-20T25:00:00Z"})
    void thePaymentListRefusesParametersOutsideTheAllowlist(String query) {
        assertProblem(admin.get(PAYMENTS + "?" + query), 400, "VALIDATION_FAILED");
    }

    // ---- GET /admin/events ----

    /** The event history: filters by catalog event name, aggregate and status; the payload as stored. */
    @Test
    void theEventListShowsTheOutboxHistory() {
        JsonNode orderEvents = okPage(admin.get(EVENTS + "?eventType=OrderCreated&sort=createdAt,asc"));
        assertThat(ids(orderEvents, "aggregateId")).containsExactly(id(confirmed.orderId()), id(failed.orderId()),
                id(pending.orderId()));
        assertThat(orderEvents.get("totalElements").asLong()).isEqualTo(3);

        JsonNode page = okPage(admin.get(EVENTS + "?aggregateType=ORDER&aggregateId=" + pending.orderId()));
        assertThat(page.get("items")).hasSize(1);
        JsonNode event = page.get("items").get(0);
        assertThat(event.get("eventId").asString()).isEqualTo(id(pending.eventId()));
        assertThat(event.get("aggregateType").asString()).isEqualTo("ORDER");
        assertThat(event.get("eventType").asString()).isEqualTo("OrderCreated");
        assertThat(event.get("schemaVersion").asInt()).isEqualTo(1);
        assertThat(event.get("status").asString()).isEqualTo("PENDING");
        assertThat(event.get("attemptCount").asInt()).isZero();
        assertThat(event.get("payload").get("orderId").asString()).isEqualTo(id(pending.orderId()));
        assertThat(event.get("payload").get("paymentAttemptId").asString()).isEqualTo(id(pending.attemptId()));
        assertThat(event.get("processedAt").isNull()).isTrue();
        assertThat(event.get("lastError").isNull()).isTrue();
        assertThat(event.get("nextAttemptAt").asString()).endsWith("Z");
        assertThat(event.has("lockedBy")).isFalse();

        assertThat(ids(okPage(admin.get(EVENTS + "?eventType=OrderCreated&status=PENDING")), "eventId"))
                .containsExactly(id(pending.eventId()));
        assertThat(okPage(admin.get(EVENTS + "?status=DEAD_LETTER")).get("totalElements").asLong()).isZero();
        assertThat(okPage(admin.get(EVENTS + "?eventType=ReservationCreated")).get("totalElements").asLong())
                .isEqualTo(4);
    }

    @ParameterizedTest
    @ValueSource(strings = {"eventType=ORDER_CREATED", "eventType=OrderShipped", "aggregateType=order",
            "aggregateType=CUSTOMER", "status=DONE", "aggregateId=1", "sort=eventType", "payload=x"})
    void theEventListRefusesParametersOutsideTheAllowlist(String query) {
        assertProblem(admin.get(EVENTS + "?" + query), 400, "VALIDATION_FAILED");
    }

    // ---- all lists ----

    @ParameterizedTest
    @ValueSource(strings = {RESERVATIONS, ORDERS, PAYMENTS, INVENTORY, EVENTS})
    void onlyAnAdminSeesTheLists(String path) {
        testData.createUser("customer@example.test", "CUSTOMER", PASSWORD);

        assertThat(admin.get(path).statusCode()).isEqualTo(200);
        try (ApiClient customer = new ApiClient(port).login("customer@example.test", PASSWORD)) {
            assertProblem(customer.get(path), 403, "ACCESS_DENIED");
        }
        try (ApiClient anonymous = new ApiClient(port)) {
            assertProblem(anonymous.get(path), 401, "AUTHENTICATION_REQUIRED");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {RESERVATIONS, ORDERS, PAYMENTS, INVENTORY, EVENTS})
    void theListsAreReadOnly(String path) {
        assertProblem(admin.post(path, "{}"), 405, "METHOD_NOT_ALLOWED");
    }

    // ---- helpers ----

    /**
     * An {@code ACTIVE} reservation as T1 leaves it: reservation, item, reserved stock, quota and its
     * {@code ReservationCreated} event.
     */
    private UUID activeReservation(UUID customerId, UUID productId, UUID campaignId, int quantity) {
        UUID reservationId = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO reservations (id, customer_id, campaign_id, status, expires_at)
                        VALUES (:id, :customerId, :campaignId, 'ACTIVE', clock_timestamp() + interval '10 minutes')
                        """)
                .param("id", reservationId).param("customerId", customerId).param("campaignId", campaignId).update();
        jdbcClient.sql("""
                        INSERT INTO reservation_items (id, reservation_id, product_id, quantity, unit_price, currency)
                        VALUES (gen_random_uuid(), :reservationId, :productId, :quantity, :unitPrice, 'TRY')
                        """)
                .param("reservationId", reservationId).param("productId", productId).param("quantity", quantity)
                .param("unitPrice", new BigDecimal("149.90")).update();
        assertThat(jdbcClient.sql("""
                        UPDATE inventory SET reserved_quantity = reserved_quantity + :quantity
                         WHERE product_id = :productId AND on_hand_quantity - reserved_quantity >= :quantity
                        """)
                .param("productId", productId).param("quantity", quantity).update()).isEqualTo(1);
        testData.holdQuota(campaignId, productId, customerId, quantity);
        jdbcClient.sql("""
                        INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, schema_version, payload,
                                                   status, attempt_count, processed_at)
                        VALUES (gen_random_uuid(), 'RESERVATION', :reservationId, 'ReservationCreated', 1, '{}'::jsonb,
                                'PROCESSED', 1, clock_timestamp())
                        """)
                .param("reservationId", reservationId).update();
        return reservationId;
    }

    /** {@code table} is one of the fixture's tables, never input. */
    private void setCreatedAt(String table, UUID id, String instant) {
        jdbcClient.sql("UPDATE " + table + " SET created_at = CAST(:createdAt AS timestamptz) WHERE id = :id")
                .param("createdAt", instant).param("id", id).update();
    }

    private static JsonNode okPage(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static List<String> ids(JsonNode page, String field) {
        List<String> ids = new ArrayList<>();
        page.get("items").forEach(item -> ids.add(item.get(field).asString()));
        return ids;
    }

    private static List<String> statuses(JsonNode page) {
        return ids(page, "status");
    }

    private static String id(UUID id) {
        return id.toString();
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.body()).contains("\"code\":\"" + code + "\"");
    }
}
