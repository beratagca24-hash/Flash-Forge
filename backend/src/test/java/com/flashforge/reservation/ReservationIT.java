package com.flashforge.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.flashforge.support.ApiClient;
import com.flashforge.support.PostgresIntegrationTest;
import com.flashforge.support.Repetitions;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * RES-001: {@code POST /reservations} against a real PostgreSQL. Validation (V-01 – V-09, C-04), the campaign
 * and product guards in their documented order (C-01 – C-03, C-07 – C-09), idempotency (I-01 – I-05, I-09,
 * I-10, I-15), rollback (D-03), the price snapshot (C-13), the principal rule (A-08) and the
 * {@code ReservationCreated} outbox event of T1 (OUT-001: O-01, O-02, O-18 as revised for OUT-002 – OUT-004: the
 * event is written {@code PENDING}; the dispatcher is off in the test profile, its processing is O-09 in
 * {@code OutboxDispatcherIT}). Concurrency is in
 * {@link ReservationConcurrencyIT} and {@link ReservationOversellingIT}.
 */
class ReservationIT extends PostgresIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PATH = "/api/v1/reservations";
    private static final String PASSWORD = "customer-test-password";
    private static final BigDecimal SALE_PRICE = new BigDecimal("149.90");
    private static final Duration DEFAULT_TTL = Duration.ofMinutes(10);

    @LocalServerPort
    private int port;

    @Autowired
    private DataSource dataSource;

    private ApiClient customer;
    private UUID customerId;
    private UUID productId;
    private UUID campaignId;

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

    /** V-02: one item of quantity 1, with every stored field and the response contract. */
    @Test
    void v02CreatesAnActiveReservationForTheLoggedInCustomer() {
        Instant before = databaseNow();
        HttpResponse<String> response = customer.post(PATH, body(campaignId, productId, "1"),
                "Idempotency-Key", "key-v02", "X-Correlation-ID", "corr-v02");
        Instant after = databaseNow();

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(response.headers().firstValue("Idempotent-Replayed")).isEmpty();
        JsonNode json = JSON.readTree(response.body());
        UUID reservationId = UUID.fromString(json.get("reservationId").asString());
        assertThat(response.headers().firstValue("Location")).hasValue(PATH + "/" + reservationId);
        assertThat(json.get("campaignId").asString()).isEqualTo(campaignId.toString());
        assertThat(json.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(json.get("orderId").isNull()).isTrue();
        JsonNode item = json.get("items").get(0);
        assertThat(json.get("items").size()).isEqualTo(1);
        assertThat(item.get("productId").asString()).isEqualTo(productId.toString());
        assertThat(item.get("quantity").asInt()).isEqualTo(1);
        assertThat(item.get("unitPrice").isString()).isTrue();
        assertThat(item.get("unitPrice").asString()).isEqualTo("149.90");
        assertThat(item.get("currency").asString()).isEqualTo("TRY");

        StoredReservation stored = storedReservation(reservationId);
        assertThat(stored.customerId()).isEqualTo(customerId);
        assertThat(stored.campaignId()).isEqualTo(campaignId);
        assertThat(stored.status()).isEqualTo("ACTIVE");
        assertThat(stored.correlationId()).isEqualTo("corr-v02");
        assertThat(Instant.parse(json.get("expiresAt").asString())).isEqualTo(stored.expiresAt());
        // expires_at = clock_timestamp() + ttl, on the database clock (ADR-009).
        assertThat(stored.expiresAt().minus(DEFAULT_TTL)).isBetween(before, after);
        assertThat(jdbcClient.sql("""
                        SELECT product_id = :productId AND quantity = 1 AND unit_price = 149.90 AND currency = 'TRY'
                          FROM reservation_items WHERE reservation_id = :id
                        """).param("productId", productId).param("id", reservationId)
                .query(Boolean.class).single()).isTrue();

        assertThat(invariantAssertions.stockOf(productId).reserved()).isEqualTo(1);
        assertThat(jdbcClient.sql("""
                        SELECT scope = 'CREATE_RESERVATION' AND principal_id = :customerId AND idempotency_key = 'key-v02'
                               AND response_status = 201 AND response_body ->> 'reservationId' = :reservationId
                               AND char_length(request_hash) = 64
                          FROM idempotency_records
                        """).param("customerId", customerId).param("reservationId", reservationId.toString())
                .query(Boolean.class).single()).isTrue();
        invariantAssertions.assertReservedQuantityMatchesHoldingReservations();
        invariantAssertions.assertQuotaHeldMatchesHoldingReservations();
    }

    /** V-07: the default upper bound is accepted. */
    @Test
    void v07AcceptsTheMaximumQuantity() {
        assertThat(reserve("key-v07", body(campaignId, productId, "5")).statusCode()).isEqualTo(201);
        assertThat(invariantAssertions.stockOf(productId).reserved()).isEqualTo(5);
    }

    /** V-01, V-03 – V-06, V-08, V-09 and C-04: {@code 400}, and nothing is written. */
    @ParameterizedTest
    @ValueSource(strings = {
            "{\"campaignId\":\"{C}\"}",
            "{\"campaignId\":\"{C}\",\"items\":[]}",
            "{\"campaignId\":\"{C}\",\"items\":null}",
            "{\"campaignId\":\"{C}\",\"items\":[{\"productId\":\"{P}\",\"quantity\":1},{\"productId\":\"{OTHER}\",\"quantity\":1}]}",
            "{\"campaignId\":\"{C}\",\"items\":[{\"productId\":\"{P}\",\"quantity\":1},{\"productId\":\"{P}\",\"quantity\":1}]}",
            "{\"campaignId\":\"{C}\",\"items\":[{\"productId\":\"{P}\",\"quantity\":0}]}",
            "{\"campaignId\":\"{C}\",\"items\":[{\"productId\":\"{P}\",\"quantity\":-1}]}",
            "{\"campaignId\":\"{C}\",\"items\":[{\"productId\":\"{P}\",\"quantity\":6}]}",
            "{\"campaignId\":\"{C}\",\"items\":[{\"productId\":\"{P}\",\"quantity\":1.5}]}",
            "{\"campaignId\":\"{C}\",\"items\":[{\"productId\":\"{P}\",\"quantity\":1.0}]}",
            "{\"campaignId\":\"{C}\",\"items\":[{\"productId\":\"{P}\",\"quantity\":\"2\"}]}",
            "{\"campaignId\":\"{C}\",\"items\":[{\"productId\":\"{P}\",\"quantity\":null}]}",
            "{\"campaignId\":\"{C}\",\"items\":[{\"productId\":\"{P}\"}]}",
            "{\"campaignId\":\"{C}\",\"items\":[{\"productId\":\"{P}\",\"quantity\":true}]}",
            "{\"campaignId\":\"{C}\",\"items\":[{\"quantity\":1}]}",
            "{\"campaignId\":\"{C}\",\"items\":[null]}",
            "{\"items\":[{\"productId\":\"{P}\",\"quantity\":1}]}",
            "{\"campaignId\":\"not-a-uuid\",\"items\":[{\"productId\":\"{P}\",\"quantity\":1}]}"
    })
    void rejectsAnInvalidRequest(String template) {
        String json = template.replace("{C}", campaignId.toString()).replace("{P}", productId.toString())
                .replace("{OTHER}", UUID.randomUUID().toString());

        assertProblem(reserve("key-invalid", json), 400, "VALIDATION_FAILED");
        assertNothingWritten();
    }

    /** I-09: a missing key, a key of 256 characters and a key with other characters are rejected. */
    @Test
    void i09RejectsAMissingOrMalformedIdempotencyKey() {
        String json = body(campaignId, productId, "1");

        assertProblem(customer.post(PATH, json), 400, "IDEMPOTENCY_KEY_MISSING");
        assertProblem(reserve("a".repeat(256), json), 400, "IDEMPOTENCY_KEY_INVALID");
        assertProblem(reserve("has space", json), 400, "IDEMPOTENCY_KEY_INVALID");
        assertProblem(reserve("dot.not.allowed", json), 400, "IDEMPOTENCY_KEY_INVALID");
        assertNothingWritten();

        assertThat(reserve("A-z_0-9" + "k".repeat(248), json).statusCode()).isEqualTo(201);
    }

    /** C-01: a campaign ended early by the admin. */
    @Test
    void c01AnEndedCampaignIsNotActive() {
        jdbcClient.sql("UPDATE campaigns SET status = 'ENDED' WHERE id = :id").param("id", campaignId).update();

        assertProblem(reserve("key-c01", body(campaignId, productId, "1")), 409, "CAMPAIGN_NOT_ACTIVE");
        assertNothingWritten();
    }

    /** C-02: before {@code starts_at} and after {@code ends_at}, on the database clock. */
    @Test
    void c02ACampaignOutsideItsTimeRangeIsNotActive() {
        moveCampaign("clock_timestamp() + interval '1 hour'", "clock_timestamp() + interval '2 hours'");
        assertProblem(reserve("key-c02-early", body(campaignId, productId, "1")), 409, "CAMPAIGN_NOT_ACTIVE");

        moveCampaign("clock_timestamp() - interval '2 hours'", "clock_timestamp() - interval '1 second'");
        assertProblem(reserve("key-c02-late", body(campaignId, productId, "1")), 409, "CAMPAIGN_NOT_ACTIVE");
        assertNothingWritten();
    }

    /** C-03: a product that is not in the campaign, and one that is in it but not {@code ACTIVE}. */
    @ParameterizedTest
    @ValueSource(strings = {"INACTIVE", "ARCHIVED"})
    void c03AProductOutsideTheCampaignOrNotActiveIsNotOnSale(String status) {
        UUID outsider = testData.createProductWithStock(10);
        assertProblem(reserve("key-c03-outside", body(campaignId, outsider, "1")), 409, "PRODUCT_NOT_IN_CAMPAIGN");

        jdbcClient.sql("UPDATE products SET status = :status WHERE id = :id")
                .param("status", status).param("id", productId).update();
        assertProblem(reserve("key-c03-" + status, body(campaignId, productId, "1")), 409, "PRODUCT_NOT_IN_CAMPAIGN");
        assertNothingWritten();
    }

    /** C-07, C-08 and C-09: unknown campaign, unknown product, draft campaign. */
    @Test
    void c07c08c09UnknownOrDraftIsNotFound() {
        assertProblem(reserve("key-c07", body(UUID.randomUUID(), productId, "1")), 404, "CAMPAIGN_NOT_FOUND");
        assertProblem(reserve("key-c08", body(campaignId, UUID.randomUUID(), "1")), 404, "PRODUCT_NOT_FOUND");

        UUID draft = testData.createDraftCampaign();
        testData.addToCampaign(draft, productId, SALE_PRICE);
        assertProblem(reserve("key-c09", body(draft, productId, "1")), 404, "CAMPAIGN_NOT_FOUND");
        assertNothingWritten();
    }

    /** The first failing guard wins, in the order of ApiSpecification.md §4.5. */
    @Test
    void guardsAreCheckedInTheDocumentedOrder() {
        UUID draft = testData.createDraftCampaign();
        assertProblem(reserve("key-order-1", body(draft, UUID.randomUUID(), "1")), 404, "CAMPAIGN_NOT_FOUND");

        UUID outsiderWithoutStock = testData.createProductWithStock(0);
        jdbcClient.sql("UPDATE campaigns SET status = 'ENDED' WHERE id = :id").param("id", campaignId).update();
        assertProblem(reserve("key-order-2", body(campaignId, UUID.randomUUID(), "1")), 404, "PRODUCT_NOT_FOUND");
        assertProblem(reserve("key-order-3", body(campaignId, outsiderWithoutStock, "1")), 409, "CAMPAIGN_NOT_ACTIVE");

        UUID open = testData.createActiveCampaign(testData.createProductWithStock(1), SALE_PRICE);
        assertProblem(reserve("key-order-4", body(open, outsiderWithoutStock, "1")), 409, "PRODUCT_NOT_IN_CAMPAIGN");
        assertNothingWritten();
    }

    /**
     * I-01: the same key and body again replay the stored response: same status and body, {@code Location} built
     * again, {@code Idempotent-Replayed: true}, one reservation. Field order, whitespace and ignored fields do not
     * change the request hash.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void i01TheSameRequestAgainIsReplayed() {
        HttpResponse<String> first = reserve("key-i01", body(campaignId, productId, "2"));
        String reordered = "{ \"items\" : [ { \"quantity\" : 2, \"productId\" : \"" + productId + "\" } ],"
                + " \"customerId\": \"" + UUID.randomUUID() + "\", \"campaignId\" : \"" + campaignId + "\" }";
        HttpResponse<String> second = reserve("key-i01", reordered);

        assertThat(first.statusCode()).isEqualTo(201);
        assertThat(second.statusCode()).isEqualTo(201);
        assertThat(second.headers().firstValue("Idempotent-Replayed")).hasValue("true");
        assertThat(second.body()).isEqualTo(first.body());
        assertThat(second.headers().firstValue("Location")).isEqualTo(first.headers().firstValue("Location"));
        assertThat(count("reservations")).isEqualTo(1);
        assertThat(count("idempotency_records")).isEqualTo(1);
        assertThat(invariantAssertions.stockOf(productId).reserved()).isEqualTo(2);
    }

    /** I-02: the same key with different content is refused and changes nothing. */
    @Test
    void i02TheSameKeyWithDifferentContentIsRefused() {
        assertThat(reserve("key-i02", body(campaignId, productId, "1")).statusCode()).isEqualTo(201);

        assertProblem(reserve("key-i02", body(campaignId, productId, "2")), 409, "IDEMPOTENCY_KEY_REUSED");

        assertThat(count("reservations")).isEqualTo(1);
        assertThat(invariantAssertions.stockOf(productId).reserved()).isEqualTo(1);
    }

    /**
     * I-03 and D-03: insufficient stock rolls everything back, the idempotency claim and the outbox event
     * included. I-04: once stock is free, the same key and body run again and succeed, with exactly one
     * {@code ReservationCreated} event, which carries the successful request's correlation ID.
     */
    @Test
    void i03i04AFailedRequestLeavesNoRecordAndRunsAgain() {
        UUID scarce = testData.createProductWithStock(3, 3);
        UUID scarceCampaign = testData.createActiveCampaign(scarce, SALE_PRICE);
        String json = body(scarceCampaign, scarce, "3");

        assertProblem(customer.post(PATH, json, "Idempotency-Key", "key-i03", "X-Correlation-ID", "corr-i03-refused"),
                409, "INSUFFICIENT_STOCK");
        assertThat(count("idempotency_records")).isZero();
        assertThat(count("reservations")).isZero();
        assertThat(count("outbox_events")).isZero();
        assertThat(invariantAssertions.stockOf(scarce).reserved()).isEqualTo(3);

        jdbcClient.sql("UPDATE inventory SET reserved_quantity = 0 WHERE product_id = :id").param("id", scarce).update();
        HttpResponse<String> retried = customer.post(PATH, json, "Idempotency-Key", "key-i03",
                "X-Correlation-ID", "corr-i03-retried");

        assertThat(retried.statusCode()).isEqualTo(201);
        assertThat(retried.headers().firstValue("Idempotent-Replayed")).isEmpty();
        assertThat(count("reservations")).isEqualTo(1);
        assertThat(count("outbox_events")).isEqualTo(1);
        assertReservationCreatedEvent(reservationId(retried), scarceCampaign, scarce, 3, "corr-i03-retried");
        assertThat(invariantAssertions.stockOf(scarce).reserved()).isEqualTo(3);
        invariantAssertions.assertReservedQuantityMatchesHoldingReservations();
        invariantAssertions.assertQuotaHeldMatchesHoldingReservations();
        invariantAssertions.assertEveryReservationHasExactlyOneCreatedEvent();
    }

    /**
     * O-01 for T1: the reservation and its {@code ReservationCreated} event are committed together. The event has
     * the reservation as aggregate, the payload of Architecture.md §6.9 and nothing else (no customer data), and
     * the request's correlation ID. O-18 (revised 22.12.2026): the event is written {@code PENDING}, unattempted and
     * unprocessed; nothing in the request processes it (the dispatcher, off in the test profile, does that after
     * the commit: O-09 in {@code OutboxDispatcherIT}). A replay writes no second event.
     */
    @Test
    void o01o18TheReservationIsCreatedWithOnePendingEvent() {
        HttpResponse<String> response = customer.post(PATH, body(campaignId, productId, "2"),
                "Idempotency-Key", "key-o01", "X-Correlation-ID", "corr-o01");
        UUID reservationId = reservationId(response);

        assertReservationCreatedEvent(reservationId, campaignId, productId, 2, "corr-o01");
        String payload = jdbcClient.sql("SELECT payload::text FROM outbox_events").query(String.class).single();
        assertThat(payload).doesNotContain(customerId.toString(), "customer@example.test", "customer", "price",
                "149.90");

        assertThat(reservationId(reserve("key-o01", body(campaignId, productId, "2")))).isEqualTo(reservationId);
        assertThat(count("outbox_events")).isEqualTo(1);
        assertReservationCreatedEvent(reservationId, campaignId, productId, 2, "corr-o01");
        invariantAssertions.assertEveryReservationHasExactlyOneCreatedEvent();
    }

    /** The writes O-02 makes fail, each {@link Repetitions#CHAOS} times (TEST-009). */
    static Stream<Arguments> o02FailingWrites() {
        return Repetitions.times(Repetitions.CHAOS, Arguments.of("BEFORE INSERT ON outbox_events"),
                Arguments.of("BEFORE UPDATE ON idempotency_records"));
    }

    /**
     * O-02 for T1: a failure in the transaction rolls back the reservation and its event together, whether the
     * event insert itself fails or a later step (the idempotency completion after it). A retry then succeeds.
     */
    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("o02FailingWrites")
    void o02AFailureInTheTransactionRollsBackTheReservationAndItsEvent(String triggerEvent) {
        String json = body(campaignId, productId, "1");
        jdbcClient.sql("""
                CREATE FUNCTION fail_reservation_transaction() RETURNS trigger LANGUAGE plpgsql
                AS $$ BEGIN RAISE EXCEPTION 'forced reservation failure'; END; $$
                """).update();
        jdbcClient.sql("CREATE TRIGGER fail_reservation_transaction " + triggerEvent
                + " FOR EACH ROW EXECUTE FUNCTION fail_reservation_transaction()").update();
        String table = triggerEvent.substring(triggerEvent.lastIndexOf(' ') + 1);
        try {
            assertProblem(reserve("key-o02", json), 500, "INTERNAL_ERROR");
        } finally {
            jdbcClient.sql("DROP TRIGGER fail_reservation_transaction ON " + table).update();
            jdbcClient.sql("DROP FUNCTION fail_reservation_transaction()").update();
        }
        assertNothingWritten();

        UUID reservationId = reservationId(customer.post(PATH, json, "Idempotency-Key", "key-o02",
                "X-Correlation-ID", "corr-o02"));
        assertThat(count("outbox_events")).isEqualTo(1);
        assertReservationCreatedEvent(reservationId, campaignId, productId, 1, "corr-o02");
        invariantAssertions.assertAllStateInvariants();
        invariantAssertions.assertEveryReservationHasExactlyOneCreatedEvent();
    }

    /** I-05: an unexpected failure just before commit (forced by a trigger) leaves nothing; a retry succeeds. */
    @RepeatedTest(Repetitions.CHAOS)
    void i05AnUnexpectedFailureBeforeCommitLeavesNoRecord() {
        String json = body(campaignId, productId, "1");
        jdbcClient.sql("""
                CREATE FUNCTION fail_reservation_item_insert() RETURNS trigger LANGUAGE plpgsql
                AS $$ BEGIN RAISE EXCEPTION 'forced reservation failure'; END; $$
                """).update();
        jdbcClient.sql("""
                CREATE TRIGGER fail_reservation_item_insert BEFORE INSERT ON reservation_items
                FOR EACH ROW EXECUTE FUNCTION fail_reservation_item_insert()
                """).update();
        try {
            assertProblem(reserve("key-i05", json), 500, "INTERNAL_ERROR");
        } finally {
            jdbcClient.sql("DROP TRIGGER fail_reservation_item_insert ON reservation_items").update();
            jdbcClient.sql("DROP FUNCTION fail_reservation_item_insert()").update();
        }
        assertNothingWritten();

        HttpResponse<String> retried = reserve("key-i05", json);
        assertThat(retried.statusCode()).isEqualTo(201);
        assertThat(retried.headers().firstValue("Idempotent-Replayed")).isEmpty();
        assertThat(count("reservations")).isEqualTo(1);
        assertThat(count("idempotency_records")).isEqualTo(1);
        invariantAssertions.assertAllStateInvariants();
        invariantAssertions.assertEveryReservationHasExactlyOneCreatedEvent();
    }

    /** I-10: two customers using the same key get two independent reservations and their own replays. */
    @Test
    void i10TheSameKeyOfTwoCustomersDoesNotMix() {
        UUID otherId = testData.createUser("other@example.test", "CUSTOMER", PASSWORD);
        try (ApiClient other = new ApiClient(port).login("other@example.test", PASSWORD)) {
            HttpResponse<String> mine = reserve("shared-key", body(campaignId, productId, "1"));
            HttpResponse<String> theirs = other.post(PATH, body(campaignId, productId, "2"), "Idempotency-Key",
                    "shared-key");

            assertThat(mine.statusCode()).isEqualTo(201);
            assertThat(theirs.statusCode()).isEqualTo(201);
            assertThat(theirs.headers().firstValue("Idempotent-Replayed")).isEmpty();
            UUID myReservation = reservationId(mine);
            UUID theirReservation = reservationId(theirs);
            assertThat(myReservation).isNotEqualTo(theirReservation);
            assertThat(storedReservation(myReservation).customerId()).isEqualTo(customerId);
            assertThat(storedReservation(theirReservation).customerId()).isEqualTo(otherId);

            assertThat(reservationId(reserve("shared-key", body(campaignId, productId, "1")))).isEqualTo(myReservation);
            assertThat(reservationId(other.post(PATH, body(campaignId, productId, "2"), "Idempotency-Key",
                    "shared-key"))).isEqualTo(theirReservation);
        }
        assertThat(count("reservations")).isEqualTo(2);
        assertThat(invariantAssertions.stockOf(productId).reserved()).isEqualTo(3);
    }

    /**
     * I-15: a request that ends in {@code 503 SERVICE_BUSY} (inventory row locked past lock_timeout, retries used up)
     * leaves nothing behind; the same key afterwards is processed normally, once.
     */
    @Test
    void i15TheSameKeyAfterServiceBusyIsProcessedOnce() throws Exception {
        String json = body(campaignId, productId, "1");
        HttpResponse<String> busy;
        try (Connection lockHolder = dataSource.getConnection()) {
            lockHolder.setAutoCommit(false);
            try (PreparedStatement lock = lockHolder.prepareStatement(
                    "SELECT 1 FROM inventory WHERE product_id = ? FOR UPDATE")) {
                lock.setObject(1, productId);
                lock.execute();
            }
            busy = reserve("key-i15", json);
            lockHolder.rollback();
        }
        assertProblem(busy, 503, "SERVICE_BUSY");
        assertThat(busy.headers().firstValue("Retry-After")).hasValue("1");
        assertNothingWritten();

        HttpResponse<String> retried = reserve("key-i15", json);
        assertThat(retried.statusCode()).isEqualTo(201);
        assertThat(retried.headers().firstValue("Idempotent-Replayed")).isEmpty();
        assertThat(count("reservations")).isEqualTo(1);
        assertThat(invariantAssertions.stockOf(productId).reserved()).isEqualTo(1);
    }

    /** A-08: a customer ID in the body is ignored; the reservation belongs to the logged-in customer. */
    @Test
    void a08ACustomerIdInTheBodyIsIgnored() {
        UUID someoneElse = testData.createUser();
        String json = "{\"customerId\":\"" + someoneElse + "\",\"campaignId\":\"" + campaignId
                + "\",\"items\":[{\"productId\":\"" + productId + "\",\"quantity\":1}]}";

        HttpResponse<String> response = reserve("key-a08", json);

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(storedReservation(reservationId(response)).customerId()).isEqualTo(customerId);
        assertThat(jdbcClient.sql("SELECT principal_id FROM idempotency_records").query(UUID.class).single())
                .isEqualTo(customerId);
    }

    /**
     * C-13: the sale price is a snapshot. A later price change leaves the stored item and the replayed response
     * alone; a new reservation takes the new price. (The {@code GET} part of C-13 belongs to RES-002.)
     */
    @Test
    void c13ThePriceIsASnapshot() {
        HttpResponse<String> first = reserve("key-c13-1", body(campaignId, productId, "1"));
        UUID firstReservation = reservationId(first);

        jdbcClient.sql("UPDATE campaign_products SET sale_price = 120.00 WHERE campaign_id = :c AND product_id = :p")
                .param("c", campaignId).param("p", productId).update();

        assertThat(itemPrice(firstReservation)).isEqualByComparingTo("149.90");
        HttpResponse<String> replayed = reserve("key-c13-1", body(campaignId, productId, "1"));
        assertThat(unitPrice(replayed)).isEqualTo("149.90");

        HttpResponse<String> second = reserve("key-c13-2", body(campaignId, productId, "1"));
        assertThat(unitPrice(second)).isEqualTo("120.00");
        assertThat(itemPrice(reservationId(second))).isEqualByComparingTo("120.00");
    }

    /** Session and CSRF are required (ApiSpecification.md §4.5). */
    @Test
    void needsASessionAndTheCsrfToken() {
        String json = body(campaignId, productId, "1");
        assertProblem(customer.postWithoutCsrf(PATH, json), 403, "CSRF_TOKEN_INVALID");

        try (ApiClient anonymous = new ApiClient(port)) {
            anonymous.get("/api/v1/auth/csrf");
            assertProblem(anonymous.post(PATH, json, "Idempotency-Key", "key-anonymous"), 401,
                    "AUTHENTICATION_REQUIRED");
        }
        assertNothingWritten();
    }

    /**
     * Creating a reservation is for customers only (user decision, 22.12.2026); an ADMIN is refused with
     * {@code 403 ACCESS_DENIED} in the security filter chain, before anything is written. The rejection comes
     * before the controller (also without an {@code Idempotency-Key}), and the CSRF check still answers first.
     */
    @Test
    void anAdminCannotCreateAReservation() {
        testData.createUser("admin@example.test", "ADMIN", PASSWORD);
        String json = body(campaignId, productId, "1");
        try (ApiClient admin = new ApiClient(port).login("admin@example.test", PASSWORD)) {
            HttpResponse<String> refused = admin.post(PATH, json, "Idempotency-Key", "key-admin");
            assertProblem(refused, 403, "ACCESS_DENIED");
            assertThat(refused.headers().firstValue("Content-Type")).hasValueSatisfying(
                    type -> assertThat(type).startsWith("application/problem+json"));
            assertThat(refused.body()).contains("\"correlationId\":");
            assertProblem(admin.post(PATH, json), 403, "ACCESS_DENIED");
            assertProblem(admin.postWithoutCsrf(PATH, json), 403, "CSRF_TOKEN_INVALID");
        }
        assertNothingWritten();

        assertThat(reserve("key-customer", json).statusCode()).isEqualTo(201);
    }

    private HttpResponse<String> reserve(String key, String json) {
        return customer.post(PATH, json, "Idempotency-Key", key);
    }

    private static String body(UUID campaign, UUID product, String quantity) {
        return "{\"campaignId\":\"" + campaign + "\",\"items\":[{\"productId\":\"" + product + "\",\"quantity\":"
                + quantity + "}]}";
    }

    private void moveCampaign(String startsAt, String endsAt) {
        jdbcClient.sql("UPDATE campaigns SET starts_at = " + startsAt + ", ends_at = " + endsAt + " WHERE id = :id")
                .param("id", campaignId).update();
    }

    /**
     * Negative outcomes change neither stock nor reservations nor idempotency records nor the outbox
     * (TestingStrategy §3.4.5).
     */
    private void assertNothingWritten() {
        assertThat(count("reservations")).isZero();
        assertThat(count("reservation_items")).isZero();
        assertThat(count("idempotency_records")).isZero();
        assertThat(count("outbox_events")).isZero();
        assertThat(jdbcClient.sql("SELECT coalesce(sum(reserved_quantity), 0) FROM inventory").query(Long.class)
                .single()).isZero();
        assertThat(jdbcClient.sql("SELECT coalesce(sum(held_quantity), 0) FROM customer_campaign_quotas")
                .query(Long.class).single()).as("customer quota held").isZero();
    }

    private long count(String table) {
        return jdbcClient.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }

    private Instant databaseNow() {
        return jdbcClient.sql("SELECT clock_timestamp()").query(OffsetDateTime.class).single().toInstant();
    }

    private StoredReservation storedReservation(UUID reservationId) {
        return jdbcClient.sql("""
                        SELECT customer_id, campaign_id, status, expires_at, correlation_id
                          FROM reservations WHERE id = :id
                        """)
                .param("id", reservationId)
                .query((rs, rowNum) -> new StoredReservation(rs.getObject("customer_id", UUID.class),
                        rs.getObject("campaign_id", UUID.class), rs.getString("status"),
                        rs.getObject("expires_at", OffsetDateTime.class).toInstant(), rs.getString("correlation_id")))
                .single();
    }

    /**
     * The single outbox event of the reservation: a {@code PENDING}, unattempted, unleased, unprocessed
     * {@code ReservationCreated} (schema version 1) with exactly the payload fields of Architecture.md §6.9.
     */
    private void assertReservationCreatedEvent(UUID reservationId, UUID campaign, UUID product, int quantity,
            String correlationId) {
        Map<String, Object> event = jdbcClient.sql("""
                        SELECT aggregate_type, event_type, schema_version, status, attempt_count, correlation_id,
                               locked_by, locked_until, processed_at, payload::text AS payload
                          FROM outbox_events WHERE aggregate_id = :id
                        """).param("id", reservationId).query().singleRow();
        assertThat(event).containsEntry("aggregate_type", "RESERVATION")
                .containsEntry("event_type", "ReservationCreated")
                .containsEntry("schema_version", 1)
                .containsEntry("status", "PENDING")
                .containsEntry("attempt_count", 0)
                .containsEntry("correlation_id", correlationId)
                .containsEntry("locked_by", null)
                .containsEntry("locked_until", null)
                .containsEntry("processed_at", null);
        JsonNode payload = JSON.readTree((String) event.get("payload"));
        assertThat(payload.propertyNames())
                .containsExactlyInAnyOrder("reservationId", "campaignId", "productId", "quantity", "expiresAt");
        assertThat(payload.get("reservationId").asString()).isEqualTo(reservationId.toString());
        assertThat(payload.get("campaignId").asString()).isEqualTo(campaign.toString());
        assertThat(payload.get("productId").asString()).isEqualTo(product.toString());
        assertThat(payload.get("quantity").isInt()).isTrue();
        assertThat(payload.get("quantity").asInt()).isEqualTo(quantity);
        assertThat(Instant.parse(payload.get("expiresAt").asString()))
                .isEqualTo(storedReservation(reservationId).expiresAt());
    }

    private BigDecimal itemPrice(UUID reservationId) {
        return jdbcClient.sql("SELECT unit_price FROM reservation_items WHERE reservation_id = :id")
                .param("id", reservationId).query(BigDecimal.class).single();
    }

    private static UUID reservationId(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(201);
        return UUID.fromString(JSON.readTree(response.body()).get("reservationId").asString());
    }

    private static String unitPrice(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(201);
        return JSON.readTree(response.body()).get("items").get(0).get("unitPrice").asString();
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.body()).contains("\"code\":\"" + code + "\"");
    }

    private record StoredReservation(UUID customerId, UUID campaignId, String status, Instant expiresAt,
            String correlationId) {
    }
}
