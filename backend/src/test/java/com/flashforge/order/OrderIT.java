package com.flashforge.order;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.flashforge.support.ApiClient;
import com.flashforge.support.InvariantAssertions.StockSnapshot;
import com.flashforge.support.PostgresIntegrationTest;
import com.flashforge.support.Repetitions;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * ORD-001: {@code POST /orders} (transition T2, {@code ApiSpecification.md} §4.7, {@code Architecture.md} §6.2)
 * against a real PostgreSQL. What one order writes (order, item, {@code PENDING} attempt, {@code OrderCreated}
 * event, the reservation {@code PAYMENT_PENDING}, stock unchanged), the guards in their documented order (L-01's T2
 * part, L-05, L-06), an ended campaign (L-10), idempotency (I-14 and the shared rules of §1.1), ownership (A-03),
 * rollback and the order number format. Concurrency and lock waits (L-04, L-07, L-08) are in
 * {@link OrderConcurrencyIT} and {@link OrderLockWaitIT}.
 */
class OrderIT extends PostgresIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PATH = "/api/v1/orders";
    private static final String RESERVATIONS = "/api/v1/reservations";
    private static final String PASSWORD = "customer-test-password";
    private static final BigDecimal SALE_PRICE = new BigDecimal("149.90");

    @LocalServerPort
    private int port;

    private ApiClient customer;
    private UUID customerId;
    private UUID productId;
    private UUID campaignId;
    private int reservationKeys;

    @BeforeEach
    void setUp() {
        customerId = testData.createUser("customer@example.test", "CUSTOMER", PASSWORD);
        customer = new ApiClient(port).login("customer@example.test", PASSWORD);
        productId = testData.createProductWithStock(10);
        campaignId = testData.createActiveCampaign(productId, SALE_PRICE);
    }

    @AfterEach
    void closeClient() {
        customer.close();
    }

    /**
     * T2 in one transaction: {@code 201} with {@code Location} and the §4.7 body; the reservation is
     * {@code PAYMENT_PENDING}; one {@code PENDING_PAYMENT} order whose total comes from the price snapshot
     * (2 × 149.90); one item; one {@code PENDING} attempt (number 1, never sent: no dispatch, no lease); one
     * {@code PENDING} {@code OrderCreated} event with the catalog payload; the stock stays reserved.
     */
    @Test
    void createsAnOrderFromTheReservation() {
        UUID reservationId = reserve(2);
        long eventsBefore = count("outbox_events");

        HttpResponse<String> response = customer.post(PATH, body(reservationId), "Idempotency-Key", "key-order",
                "X-Correlation-ID", "corr-order");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        assertThat(response.headers().firstValue("Idempotent-Replayed")).isEmpty();
        JsonNode json = JSON.readTree(response.body());
        UUID orderId = UUID.fromString(json.get("orderId").asString());
        assertThat(response.headers().firstValue("Location")).hasValue(PATH + "/" + orderId);
        assertThat(fieldNames(json)).containsExactlyInAnyOrder("orderId", "orderNumber", "reservationId", "status",
                "paymentStatus", "totalAmount", "currency");
        assertThat(json.get("reservationId").asString()).isEqualTo(reservationId.toString());
        assertThat(json.get("status").asString()).isEqualTo("PENDING_PAYMENT");
        assertThat(json.get("paymentStatus").asString()).isEqualTo("PENDING");
        assertThat(json.get("totalAmount").isString()).isTrue();
        assertThat(json.get("totalAmount").asString()).isEqualTo("299.80");
        assertThat(json.get("currency").asString()).isEqualTo("TRY");
        String orderNumber = json.get("orderNumber").asString();
        assertThat(orderNumber).matches("FF-\\d{4}-\\d{6,}").startsWith("FF-" + databaseYear() + "-");

        assertThat(reservationStatus(reservationId)).isEqualTo("PAYMENT_PENDING");
        assertThat(jdbcClient.sql("""
                        SELECT order_number = :orderNumber AND reservation_id = :reservationId
                               AND customer_id = :customerId AND status = 'PENDING_PAYMENT' AND total_amount = 299.80
                               AND currency = 'TRY'
                          FROM orders WHERE id = :id
                        """).param("orderNumber", orderNumber).param("reservationId", reservationId)
                .param("customerId", customerId).param("id", orderId).query(Boolean.class).single()).isTrue();
        assertThat(jdbcClient.sql("""
                        SELECT product_id = :productId AND quantity = 2 AND unit_price = 149.90 AND line_total = 299.80
                          FROM order_items WHERE order_id = :id
                        """).param("productId", productId).param("id", orderId).query(Boolean.class).single()).isTrue();
        UUID attemptId = jdbcClient.sql("""
                        SELECT id FROM payment_attempts
                         WHERE order_id = :id AND attempt_number = 1 AND provider = 'SIMULATED' AND status = 'PENDING'
                           AND amount = 299.80 AND currency = 'TRY' AND correlation_id = 'corr-order'
                           AND authorization_started_at IS NULL AND authorize_request_count = 0
                           AND locked_by IS NULL AND next_reconcile_at IS NULL AND reconcile_deadline_at IS NULL
                           AND failure_code IS NULL
                        """).param("id", orderId).query(UUID.class).single();

        assertThat(count("outbox_events")).isEqualTo(eventsBefore + 1);
        assertThat(jdbcClient.sql("""
                        SELECT aggregate_type = 'ORDER' AND schema_version = 1 AND status = 'PENDING'
                               AND attempt_count = 0 AND processed_at IS NULL AND locked_by IS NULL
                               AND correlation_id = 'corr-order'
                          FROM outbox_events WHERE event_type = 'OrderCreated' AND aggregate_id = :id
                        """).param("id", orderId).query(Boolean.class).single()).isTrue();
        JsonNode payload = JSON.readTree(jdbcClient.sql(
                        "SELECT payload::text FROM outbox_events WHERE event_type = 'OrderCreated'")
                .query(String.class).single());
        assertThat(fieldNames(payload)).containsExactlyInAnyOrder("orderId", "reservationId", "paymentAttemptId",
                "amount", "currency");
        assertThat(payload.get("orderId").asString()).isEqualTo(orderId.toString());
        assertThat(payload.get("reservationId").asString()).isEqualTo(reservationId.toString());
        assertThat(payload.get("paymentAttemptId").asString()).isEqualTo(attemptId.toString());
        assertThat(payload.get("amount").asString()).isEqualTo("299.80");
        assertThat(payload.get("currency").asString()).isEqualTo("TRY");
        assertThat(payload.toString()).doesNotContain(customerId.toString(), "customer@example.test");

        assertThat(jdbcClient.sql("""
                        SELECT scope = 'CREATE_ORDER' AND principal_id = :customerId AND idempotency_key = 'key-order'
                               AND response_status = 201 AND response_body ->> 'orderId' = :orderId
                          FROM idempotency_records WHERE scope = 'CREATE_ORDER'
                        """).param("customerId", customerId).param("orderId", orderId.toString())
                .query(Boolean.class).single()).isTrue();
        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(10, 2));
        assertInvariants();
    }

    /**
     * L-01, T2 part: from every state other than {@code ACTIVE} the conditional transition changes nothing and the
     * request gets {@code 409 RESERVATION_NOT_ACTIVE}; the status is checked before the expiry, so an expired
     * {@code EXPIRED} reservation is "not active", not "expired". No order, attempt or event; the reservation row
     * (status and {@code updated_at}), the stock and the outbox stay as they were; no idempotency record.
     */
    @ParameterizedTest
    @ValueSource(strings = {"PAYMENT_PENDING", "CONFIRMED", "EXPIRED", "RELEASED"})
    void l01NoOtherStateThanActiveCanBeOrdered(String status) {
        UUID reservationId = reserve(1);
        jdbcClient.sql("""
                        UPDATE reservations SET status = :status, expires_at = clock_timestamp() - interval '1 second'
                         WHERE id = :id
                        """).param("status", status).param("id", reservationId).update();
        Snapshot before = snapshot(reservationId);

        assertProblem(order("key-l01", reservationId), 409, "RESERVATION_NOT_ACTIVE");

        assertThat(snapshot(reservationId)).isEqualTo(before);
        assertNoOrderWritten();
    }

    /**
     * L-05: an {@code ACTIVE} reservation whose {@code expires_at} has passed on the database clock (the expiry
     * worker has not run yet) cannot be ordered: {@code 409 RESERVATION_EXPIRED}, nothing changes, and the
     * reservation stays {@code ACTIVE} for the worker.
     */
    @Test
    void l05AnActiveReservationPastItsExpiryIsExpired() {
        UUID reservationId = reserve(1);
        jdbcClient.sql("UPDATE reservations SET expires_at = clock_timestamp() - interval '1 millisecond' WHERE id = :id")
                .param("id", reservationId).update();
        Snapshot before = snapshot(reservationId);

        assertProblem(order("key-l05", reservationId), 409, "RESERVATION_EXPIRED");

        assertThat(snapshot(reservationId)).isEqualTo(before);
        assertThat(before.status()).isEqualTo("ACTIVE");
        assertNoOrderWritten();
        assertInvariants();
    }

    /**
     * L-06: a reservation that already became an order cannot be ordered again with another key:
     * {@code 409 RESERVATION_NOT_ACTIVE}; still one order, one attempt, one event.
     */
    @Test
    void l06AReservationBecomesAtMostOneOrder() {
        UUID reservationId = reserve(1);
        UUID orderId = orderId(order("key-l06-1", reservationId));

        assertProblem(order("key-l06-2", reservationId), 409, "RESERVATION_NOT_ACTIVE");

        assertThat(jdbcClient.sql("SELECT id FROM orders").query(UUID.class).single()).isEqualTo(orderId);
        assertThat(count("payment_attempts")).isEqualTo(1);
        assertThat(countEvents("OrderCreated")).isEqualTo(1);
        assertThat(count("idempotency_records WHERE scope = 'CREATE_ORDER'")).isEqualTo(1);
        assertInvariants();
    }

    /**
     * L-10: after the campaign ended (ended by an admin, or past its end), an {@code ACTIVE} reservation within its
     * TTL can still be ordered; T2 does not look at the campaign (§6.11).
     */
    @ParameterizedTest
    @ValueSource(strings = {"status = 'ENDED'", "ends_at = clock_timestamp() - interval '1 second'"})
    void l10AnActiveReservationCanBeOrderedAfterTheCampaignEnded(String ending) {
        UUID reservationId = reserve(1);
        jdbcClient.sql("UPDATE campaigns SET " + ending + " WHERE id = :id").param("id", campaignId).update();

        HttpResponse<String> response = order("key-l10", reservationId);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        assertThat(reservationStatus(reservationId)).isEqualTo("PAYMENT_PENDING");
        assertInvariants();
    }

    /**
     * I-14: the same key and body again replays the stored response ({@code Idempotent-Replayed: true},
     * {@code Location} built again) with the same {@code orderId}; no second order, attempt or
     * {@code OrderCreated} event, although the reservation is no longer {@code ACTIVE}.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void i14TheSameOrderRequestAgainIsReplayed() {
        UUID reservationId = reserve(1);
        HttpResponse<String> first = order("key-i14", reservationId);
        UUID orderId = orderId(first);

        HttpResponse<String> replayed = customer.post(PATH, "{ \"reservationId\" : \"" + reservationId + "\" }",
                "Idempotency-Key", "key-i14");

        assertThat(replayed.statusCode()).isEqualTo(201);
        assertThat(replayed.headers().firstValue("Idempotent-Replayed")).hasValue("true");
        assertThat(replayed.headers().firstValue("Location")).hasValue(PATH + "/" + orderId);
        assertThat(JSON.readTree(replayed.body())).isEqualTo(JSON.readTree(first.body()));
        assertThat(count("orders")).isEqualTo(1);
        assertThat(count("order_items")).isEqualTo(1);
        assertThat(count("payment_attempts")).isEqualTo(1);
        assertThat(countEvents("OrderCreated")).isEqualTo(1);
        assertInvariants();
    }

    /** I-02 for orders: the same key with another reservation is {@code 409 IDEMPOTENCY_KEY_REUSED}; no effect. */
    @Test
    void theSameKeyForAnotherReservationIsRefused() {
        UUID first = reserve(1);
        UUID second = reserve(1);
        orderId(order("key-reused", first));

        assertProblem(order("key-reused", second), 409, "IDEMPOTENCY_KEY_REUSED");

        assertThat(reservationStatus(second)).isEqualTo("ACTIVE");
        assertThat(count("orders")).isEqualTo(1);
        assertInvariants();
    }

    /**
     * A key belongs to its scope: the key of a reservation request can be used for the order made from it, and
     * the two records live side by side.
     */
    @Test
    void theKeyOfTheReservationCanBeUsedForTheOrder() {
        HttpResponse<String> reserved = customer.post(RESERVATIONS, reservationBody(1), "Idempotency-Key", "same-key");
        UUID reservationId = UUID.fromString(JSON.readTree(reserved.body()).get("reservationId").asString());

        assertThat(order("same-key", reservationId).statusCode()).isEqualTo(201);
        assertThat(jdbcClient.sql("SELECT scope FROM idempotency_records ORDER BY scope").query(String.class).list())
                .containsExactly("CREATE_ORDER", "CREATE_RESERVATION");
    }

    /** I-09 for orders: a missing or malformed key is refused before anything is written. */
    @Test
    void i09RejectsAMissingOrMalformedIdempotencyKey() {
        UUID reservationId = reserve(1);

        assertProblem(customer.post(PATH, body(reservationId)), 400, "IDEMPOTENCY_KEY_MISSING");
        assertProblem(order("x".repeat(256), reservationId), 400, "IDEMPOTENCY_KEY_INVALID");
        assertProblem(order("bad key!", reservationId), 400, "IDEMPOTENCY_KEY_INVALID");

        assertThat(reservationStatus(reservationId)).isEqualTo("ACTIVE");
        assertNoOrderWritten();
    }

    /**
     * {@code reservationId} is required and must be a UUID ({@code 400 VALIDATION_FAILED}); the check comes before
     * the idempotency claim, so nothing is written. A {@code customerId} in the body is ignored.
     */
    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"reservationId\":null}", "{\"reservationId\":\"not-a-uuid\"}",
            "{\"reservationId\":42}", "[]"})
    void rejectsAnInvalidBody(String json) {
        assertProblem(customer.post(PATH, json, "Idempotency-Key", "key-invalid"), 400, "VALIDATION_FAILED");
        assertNoOrderWritten();
    }

    /** A {@code customerId} in the body is ignored; the order belongs to the logged-in customer (ADR-012). */
    @Test
    void aCustomerIdInTheBodyIsIgnored() {
        UUID reservationId = reserve(1);
        UUID someoneElse = testData.createUser();

        HttpResponse<String> response = customer.post(PATH, "{\"customerId\":\"" + someoneElse
                + "\",\"reservationId\":\"" + reservationId + "\"}", "Idempotency-Key", "key-customer-id");

        assertThat(jdbcClient.sql("SELECT customer_id FROM orders WHERE id = :id").param("id", orderId(response))
                .query(UUID.class).single()).isEqualTo(customerId);
    }

    /**
     * A-03: customer B ordering customer A's reservation gets {@code 404 RESERVATION_NOT_FOUND}, the same answer as
     * for a reservation that does not exist; A's reservation does not change. An admin session (which never owns a
     * reservation: only customers reserve) gets the same {@code 404}; there is no role rule on this endpoint.
     */
    @Test
    void a03AnotherCustomersReservationIsNotFound() {
        UUID reservationId = reserve(1);
        Snapshot before = snapshot(reservationId);
        testData.createUser("other@example.test", "CUSTOMER", PASSWORD);
        testData.createUser("admin@example.test", "ADMIN", PASSWORD);

        try (ApiClient other = new ApiClient(port).login("other@example.test", PASSWORD);
                ApiClient admin = new ApiClient(port).login("admin@example.test", PASSWORD)) {
            HttpResponse<String> foreign = other.post(PATH, body(reservationId), "Idempotency-Key", "key-a03");
            HttpResponse<String> unknown = other.post(PATH, body(UUID.randomUUID()), "Idempotency-Key", "key-a03-2");

            assertProblem(foreign, 404, "RESERVATION_NOT_FOUND");
            assertProblem(unknown, 404, "RESERVATION_NOT_FOUND");
            assertThat(foreign.body()).doesNotContain("customer@example.test");
            assertProblem(admin.post(PATH, body(reservationId), "Idempotency-Key", "key-admin"), 404,
                    "RESERVATION_NOT_FOUND");
        }
        assertThat(snapshot(reservationId)).isEqualTo(before);
        assertNoOrderWritten();

        assertThat(order("key-a03", reservationId).statusCode()).isEqualTo(201);
    }

    /** Session and CSRF are required (ApiSpecification.md §4.7); a refused request writes nothing. */
    @Test
    void needsASessionAndTheCsrfToken() {
        UUID reservationId = reserve(1);
        assertProblem(customer.postWithoutCsrf(PATH, body(reservationId)), 403, "CSRF_TOKEN_INVALID");

        try (ApiClient anonymous = new ApiClient(port)) {
            anonymous.get("/api/v1/auth/csrf");
            assertProblem(anonymous.post(PATH, body(reservationId), "Idempotency-Key", "key-anonymous"), 401,
                    "AUTHENTICATION_REQUIRED");
        }
        assertThat(reservationStatus(reservationId)).isEqualTo("ACTIVE");
        assertNoOrderWritten();
    }

    /**
     * O-02 for T2: a failure at any later step (attempt insert, event insert, idempotency completion) rolls back the
     * whole transaction: no order, item, attempt, event or idempotency record, the reservation stays
     * {@code ACTIVE}. The same key afterwards is processed normally.
     */
    @ParameterizedTest
    @ValueSource(strings = {"BEFORE INSERT ON payment_attempts", "BEFORE INSERT ON outbox_events",
            "BEFORE UPDATE ON idempotency_records"})
    void aFailureInTheTransactionRollsBackTheWholeOrder(String triggerEvent) {
        UUID reservationId = reserve(1);
        Snapshot before = snapshot(reservationId);
        jdbcClient.sql("""
                CREATE FUNCTION fail_order_transaction() RETURNS trigger LANGUAGE plpgsql
                AS $$ BEGIN RAISE EXCEPTION 'forced order failure'; END; $$
                """).update();
        jdbcClient.sql("CREATE TRIGGER fail_order_transaction " + triggerEvent
                + " FOR EACH ROW EXECUTE FUNCTION fail_order_transaction()").update();
        String table = triggerEvent.substring(triggerEvent.lastIndexOf(' ') + 1);
        try {
            assertProblem(order("key-rollback", reservationId), 500, "INTERNAL_ERROR");
        } finally {
            jdbcClient.sql("DROP TRIGGER fail_order_transaction ON " + table).update();
            jdbcClient.sql("DROP FUNCTION fail_order_transaction()").update();
        }
        assertThat(snapshot(reservationId)).isEqualTo(before);
        assertNoOrderWritten();

        HttpResponse<String> retried = order("key-rollback", reservationId);
        assertThat(retried.statusCode()).as(retried.body()).isEqualTo(201);
        assertThat(retried.headers().firstValue("Idempotent-Replayed")).isEmpty();
        assertInvariants();
    }

    /**
     * Order numbers come from one sequence: consecutive orders get increasing numbers, and a number past six
     * digits is written in full, not cut ({@code lpad} would cut it).
     */
    @Test
    void orderNumbersIncreaseAndAreNeverCut() {
        String first = JSON.readTree(order("key-n1", reserve(1)).body()).get("orderNumber").asString();
        String second = JSON.readTree(order("key-n2", reserve(1)).body()).get("orderNumber").asString();
        assertThat(sequenceNumber(second)).isGreaterThan(sequenceNumber(first));

        long current = jdbcClient.sql("SELECT last_value FROM order_number_seq").query(Long.class).single();
        jdbcClient.sql("SELECT setval('order_number_seq', :value)").param("value", Math.max(current, 1_234_566L))
                .query(Long.class).single();
        String seventh = JSON.readTree(order("key-n3", reserve(1)).body()).get("orderNumber").asString();

        assertThat(seventh).matches("FF-\\d{4}-\\d{7,}");
        assertThat(sequenceNumber(seventh)).isGreaterThanOrEqualTo(1_234_567L);
        assertThat(jdbcClient.sql("SELECT order_number FROM orders ORDER BY created_at").query(String.class).list())
                .containsExactly(first, second, seventh);
    }

    private UUID reserve(int quantity) {
        HttpResponse<String> response = customer.post(RESERVATIONS, reservationBody(quantity), "Idempotency-Key",
                "reservation-" + (++reservationKeys));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return UUID.fromString(JSON.readTree(response.body()).get("reservationId").asString());
    }

    private String reservationBody(int quantity) {
        return "{\"campaignId\":\"" + campaignId + "\",\"items\":[{\"productId\":\"" + productId + "\",\"quantity\":"
                + quantity + "}]}";
    }

    private HttpResponse<String> order(String key, UUID reservationId) {
        return customer.post(PATH, body(reservationId), "Idempotency-Key", key);
    }

    private static String body(UUID reservationId) {
        return "{\"reservationId\":\"" + reservationId + "\"}";
    }

    private static UUID orderId(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return UUID.fromString(JSON.readTree(response.body()).get("orderId").asString());
    }

    private static long sequenceNumber(String orderNumber) {
        return Long.parseLong(orderNumber.substring(orderNumber.lastIndexOf('-') + 1));
    }

    private static java.util.List<String> fieldNames(JsonNode json) {
        return java.util.List.copyOf(json.propertyNames());
    }

    private int databaseYear() {
        return jdbcClient.sql("SELECT clock_timestamp()").query(OffsetDateTime.class).single()
                .withOffsetSameInstant(ZoneOffset.UTC).getYear();
    }

    private String reservationStatus(UUID reservationId) {
        return jdbcClient.sql("SELECT status FROM reservations WHERE id = :id").param("id", reservationId)
                .query(String.class).single();
    }

    /** The reservation row, the product's stock and the number of outbox events. */
    private Snapshot snapshot(UUID reservationId) {
        return jdbcClient.sql("""
                        SELECT r.status, r.updated_at, i.on_hand_quantity, i.reserved_quantity,
                               (SELECT count(*) FROM outbox_events) AS events
                          FROM reservations r
                          JOIN reservation_items ri ON ri.reservation_id = r.id
                          JOIN inventory i ON i.product_id = ri.product_id
                         WHERE r.id = :id
                        """)
                .param("id", reservationId)
                .query((rs, rowNum) -> new Snapshot(rs.getString("status"),
                        rs.getObject("updated_at", OffsetDateTime.class).toInstant(), rs.getLong("on_hand_quantity"),
                        rs.getLong("reserved_quantity"), rs.getLong("events")))
                .single();
    }

    private void assertNoOrderWritten() {
        assertThat(count("orders")).isZero();
        assertThat(count("order_items")).isZero();
        assertThat(count("payment_attempts")).isZero();
        assertThat(countEvents("OrderCreated")).isZero();
        assertThat(count("idempotency_records WHERE scope = 'CREATE_ORDER'")).isZero();
    }

    private void assertInvariants() {
        invariantAssertions.assertNoInventoryRowViolatesStockBounds();
        invariantAssertions.assertReservedQuantityMatchesHoldingReservations();
        invariantAssertions.assertEveryReservationHasExactlyOneCreatedEvent();
        invariantAssertions.assertReservationOrderAndPaymentStatesAgree();
        invariantAssertions.assertEveryOrderMatchesItsReservationAttemptAndEvent();
    }

    private long count(String tableAndCondition) {
        return jdbcClient.sql("SELECT count(*) FROM " + tableAndCondition).query(Long.class).single();
    }

    private long countEvents(String eventType) {
        return jdbcClient.sql("SELECT count(*) FROM outbox_events WHERE event_type = :type").param("type", eventType)
                .query(Long.class).single();
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.body()).contains("\"code\":\"" + code + "\"");
    }

    private record Snapshot(String status, java.time.Instant updatedAt, long onHand, long reserved, long events) {
    }
}
