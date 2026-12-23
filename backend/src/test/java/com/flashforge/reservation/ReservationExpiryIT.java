package com.flashforge.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import com.flashforge.reservation.application.ReservationExpiryWorker;
import com.flashforge.reservation.application.ReservationTransitions;
import com.flashforge.shared.correlation.CorrelationId;
import com.flashforge.support.ApiClient;
import com.flashforge.support.InvariantAssertions.StockSnapshot;
import com.flashforge.support.PostgresIntegrationTest;
import com.flashforge.support.WorkerThread;
import com.zaxxer.hikari.HikariDataSource;

import io.micrometer.core.instrument.MeterRegistry;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * RES-003 and RES-004 against a real PostgreSQL: the T3 gate (L-01, T1/T3 part), the expiry worker (L-02, L-03),
 * the outbox event of T3 as written (O-18, revised for OUT-002 – OUT-004), the worker's correlation IDs (ADR-010 §5), a record that keeps
 * failing (it does not block the others) and the worker pool under a saturated HTTP pool (D-09). Concurrency
 * (L-11, L-12) is in {@link ReservationExpiryConcurrencyIT}.
 *
 * <p>The worker's schedule is off in the test profile; rounds run through {@link ReservationExpiryWorker#runOnce}
 * on a worker scheduler thread. Expiry times are set relative to the database clock (ADR-009).
 */
class ReservationExpiryIT extends PostgresIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PATH = "/api/v1/reservations";
    private static final String PASSWORD = "customer-test-password";
    private static final BigDecimal SALE_PRICE = new BigDecimal("149.90");

    @LocalServerPort
    private int port;

    @Autowired
    private ReservationExpiryWorker worker;

    @Autowired
    private ReservationTransitions transitions;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    @Qualifier("workerTaskScheduler")
    private ThreadPoolTaskScheduler workerTaskScheduler;

    @Autowired
    @Qualifier("httpDataSource")
    private HikariDataSource httpPool;

    private ApiClient customer;
    private UUID productId;
    private UUID campaignId;
    private int keys;

    @BeforeEach
    void setUp() {
        testData.createUser("customer@example.test", "CUSTOMER", PASSWORD);
        customer = new ApiClient(port).login("customer@example.test", PASSWORD);
        productId = testData.createProductWithStock(20);
        campaignId = testData.createActiveCampaign(productId, SALE_PRICE);
    }

    @AfterEach
    void closeClient() {
        customer.close();
    }

    /**
     * L-02: an expired reservation is expired exactly once and its stock released once; a second round finds
     * nothing. A reservation whose time has not run out is not touched. The {@code ReservationExpired} event has
     * the catalog payload (§6.9) and is written {@code PENDING} (O-18 for T3; the dispatcher is off in the test
     * profile, its processing is O-09 in {@code OutboxDispatcherIT}).
     */
    @Test
    void l02o18AnExpiredReservationExpiresOnceAndReleasesItsStockOnce() {
        UUID expired = reserve(productId, campaignId, 2);
        UUID running = reserve(productId, campaignId, 3);
        expireInThePast(expired);
        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(20, 5));
        double expiredBefore = expiredCount();

        assertThat(runRound()).isEqualTo(1);

        assertThat(expiredCount()).isEqualTo(expiredBefore + 1);

        assertThat(status(expired)).isEqualTo("EXPIRED");
        assertThat(status(running)).isEqualTo("ACTIVE");
        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(20, 3));
        assertExpiredEvent(expired, productId, 2);

        assertThat(runRound()).isZero();
        assertThat(expiredCount()).isEqualTo(expiredBefore + 1);
        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(20, 3));
        assertThat(expiredEvents()).isEqualTo(1);
        assertExpiredEvent(expired, productId, 2);
        assertInvariants();
    }

    /** L-03: a {@code PAYMENT_PENDING} reservation whose {@code expires_at} has passed is never touched. */
    @Test
    void l03APaymentPendingReservationIsNotTouched() {
        UUID pending = reserve(productId, campaignId, 2);
        jdbcClient.sql("""
                        UPDATE reservations SET status = 'PAYMENT_PENDING', expires_at = clock_timestamp() - interval '1 hour'
                         WHERE id = :id
                        """).param("id", pending).update();
        String updatedAt = updatedAt(pending);

        assertThat(runRound()).isZero();

        assertThat(status(pending)).isEqualTo("PAYMENT_PENDING");
        assertThat(updatedAt(pending)).isEqualTo(updatedAt);
        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(20, 2));
        assertThat(expiredEvents()).isZero();
        assertInvariants();
    }

    /**
     * L-01, T3 part (RES-003): from every state that is not a source of T3, with {@code expires_at} in the past,
     * the conditional UPDATE changes no row: the status, the stock, the quota (CAM-003) and the outbox stay as they
     * were.
     */
    @ParameterizedTest
    @ValueSource(strings = {"PAYMENT_PENDING", "CONFIRMED", "EXPIRED", "RELEASED"})
    void l01T3FromAStateOutsideItsSourcesChangesNothing(String state) {
        UUID reservationId = reserve(productId, campaignId, 1);
        jdbcClient.sql("""
                        UPDATE reservations SET status = :state, expires_at = clock_timestamp() - interval '1 hour'
                         WHERE id = :id
                        """).param("state", state).param("id", reservationId).update();
        // Keep invariant 5: only ACTIVE and PAYMENT_PENDING reservations hold stock; a CONFIRMED one was sold (T4).
        if (!state.equals("PAYMENT_PENDING")) {
            jdbcClient.sql("""
                            UPDATE inventory SET reserved_quantity = reserved_quantity - 1,
                                   on_hand_quantity = on_hand_quantity - CASE WHEN :state = 'CONFIRMED' THEN 1 ELSE 0 END
                             WHERE product_id = :productId
                            """).param("state", state).param("productId", productId).update();
        }
        // Keep invariant 6: EXPIRED and RELEASED reservations no longer count against the customer's quota.
        if (state.equals("EXPIRED") || state.equals("RELEASED")) {
            jdbcClient.sql("UPDATE customer_campaign_quotas SET held_quantity = held_quantity - 1").update();
        }
        StockSnapshot stock = invariantAssertions.stockOf(productId);
        String quotas = jdbcClient.sql("SELECT string_agg(held_quantity::text, ',') FROM customer_campaign_quotas")
                .query(String.class).single();
        long events = count("outbox_events");

        assertThat(transitions.expire(reservationId)).isFalse();

        assertThat(status(reservationId)).isEqualTo(state);
        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(stock);
        assertThat(jdbcClient.sql("SELECT string_agg(held_quantity::text, ',') FROM customer_campaign_quotas")
                .query(String.class).single()).isEqualTo(quotas);
        assertThat(count("outbox_events")).isEqualTo(events);
        // The EXPIRED fixture was set by SQL, without its event, so the T3 event invariant is not checked here.
        invariantAssertions.assertNoInventoryRowViolatesStockBounds();
        invariantAssertions.assertReservedQuantityMatchesHoldingReservations();
        invariantAssertions.assertQuotaHeldMatchesHoldingReservations();
    }

    /**
     * L-01, T1/T3 part (RES-003): T1 creates an {@code ACTIVE} reservation holding its stock with one
     * {@code ReservationCreated} event. T3 does not apply before {@code expires_at}; once it has passed, T3
     * applies once (stock released, one {@code ReservationExpired}); repeated, it changes no row and writes
     * nothing.
     */
    @Test
    void l01T3AppliesOnlyToADueActiveReservationAndOnlyOnce() {
        UUID reservationId = reserve(productId, campaignId, 4);
        assertThat(status(reservationId)).isEqualTo("ACTIVE");
        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(20, 4));
        invariantAssertions.assertEveryReservationHasExactlyOneCreatedEvent();

        assertThat(transitions.expire(reservationId)).isFalse();
        assertThat(status(reservationId)).isEqualTo("ACTIVE");
        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(20, 4));
        assertThat(expiredEvents()).isZero();

        expireInThePast(reservationId);
        assertThat(transitions.expire(reservationId)).isTrue();
        assertThat(status(reservationId)).isEqualTo("EXPIRED");
        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(20, 0));

        assertThat(transitions.expire(reservationId)).isFalse();
        assertThat(status(reservationId)).isEqualTo("EXPIRED");
        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(20, 0));
        assertThat(expiredEvents()).isEqualTo(1);
        assertInvariants();
    }

    /**
     * ADR-010 §5: each reservation is its own unit of work with a new correlation ID, which its event carries;
     * none is the creating request's ID, and the MDC of the worker thread is empty afterwards.
     */
    @Test
    void eachExpiredReservationGetsItsOwnNewCorrelationId() {
        List<UUID> reservations = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            UUID reservationId = reserve(productId, campaignId, 1);
            expireInThePast(reservationId);
            reservations.add(reservationId);
        }

        String mdcAfterwards = WorkerThread.call(workerTaskScheduler, () -> {
            assertThat(worker.runOnce()).isEqualTo(3);
            return MDC.get(CorrelationId.MDC_KEY);
        });

        assertThat(mdcAfterwards).isNull();
        Set<String> correlationIds = new HashSet<>();
        for (UUID reservationId : reservations) {
            String eventCorrelation = jdbcClient.sql("""
                            SELECT correlation_id FROM outbox_events
                             WHERE aggregate_id = :id AND event_type = 'ReservationExpired'
                            """).param("id", reservationId).query(String.class).single();
            String requestCorrelation = jdbcClient.sql("SELECT correlation_id FROM reservations WHERE id = :id")
                    .param("id", reservationId).query(String.class).single();
            assertThat(UUID.fromString(eventCorrelation)).isNotNull();
            assertThat(eventCorrelation).isNotEqualTo(requestCorrelation);
            correlationIds.add(eventCorrelation);
        }
        assertThat(correlationIds).hasSize(3);
    }

    /**
     * A reservation whose expiry keeps failing (its stock release is forced to fail by a trigger) does not block
     * the others in the same round, even though it is the first one due. Its transaction rolls back completely:
     * it stays {@code ACTIVE} with its stock and no event. Once the cause is gone, a later round expires it.
     */
    @Test
    void aReservationThatKeepsFailingDoesNotBlockTheOthers() {
        UUID failingProduct = testData.createProductWithStock(5);
        UUID failingCampaign = testData.createActiveCampaign(failingProduct, SALE_PRICE);
        UUID failing = reserve(failingProduct, failingCampaign, 2);
        UUID first = reserve(productId, campaignId, 1);
        UUID second = reserve(productId, campaignId, 3);
        expireInThePast(failing, "3 hours");
        expireInThePast(first, "2 hours");
        expireInThePast(second, "1 hour");
        jdbcClient.sql("""
                CREATE FUNCTION fail_inventory_release() RETURNS trigger LANGUAGE plpgsql
                AS $$ BEGIN RAISE EXCEPTION 'forced release failure'; END; $$
                """).update();
        jdbcClient.sql("CREATE TRIGGER fail_inventory_release BEFORE UPDATE ON inventory FOR EACH ROW"
                + " WHEN (OLD.product_id = '" + failingProduct + "') EXECUTE FUNCTION fail_inventory_release()")
                .update();
        try {
            assertThat(runRound()).isEqualTo(2);
            assertThat(runRound()).isZero();
        } finally {
            jdbcClient.sql("DROP TRIGGER fail_inventory_release ON inventory").update();
            jdbcClient.sql("DROP FUNCTION fail_inventory_release()").update();
        }

        assertThat(status(first)).isEqualTo("EXPIRED");
        assertThat(status(second)).isEqualTo("EXPIRED");
        assertThat(status(failing)).isEqualTo("ACTIVE");
        assertThat(invariantAssertions.stockOf(failingProduct)).isEqualTo(new StockSnapshot(5, 2));
        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(20, 0));
        assertThat(expiredEvents()).isEqualTo(2);
        assertInvariants();

        assertThat(runRound()).isEqualTo(1);
        assertThat(status(failing)).isEqualTo("EXPIRED");
        assertThat(invariantAssertions.stockOf(failingProduct)).isEqualTo(new StockSnapshot(5, 0));
        assertInvariants();
    }

    /**
     * D-09: with every HTTP-pool connection taken, the expiry worker still runs on its own pool and finishes. (If
     * it used the HTTP pool it would wait for the 15 s connection timeout of the test profile and fail.)
     */
    @Test
    void d09TheWorkerProceedsWhileTheHttpPoolIsSaturated() throws Exception {
        UUID first = reserve(productId, campaignId, 2);
        UUID second = reserve(productId, campaignId, 3);
        expireInThePast(first);
        expireInThePast(second);

        List<Connection> taken = new ArrayList<>();
        Integer expired;
        try {
            for (int i = 0; i < httpPool.getMaximumPoolSize(); i++) {
                taken.add(httpPool.getConnection());
            }
            assertThat(httpPool.getHikariPoolMXBean().getIdleConnections()).isZero();
            Future<Integer> round = WorkerThread.submit(workerTaskScheduler, worker::runOnce);
            expired = WorkerThread.await(round, 10);
        } finally {
            for (Connection connection : taken) {
                connection.close();
            }
        }

        assertThat(expired).isEqualTo(2);
        assertThat(status(first)).isEqualTo("EXPIRED");
        assertThat(status(second)).isEqualTo("EXPIRED");
        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(20, 0));
        assertInvariants();
    }

    private int runRound() {
        return WorkerThread.call(workerTaskScheduler, worker::runOnce);
    }

    /** {@code flashforge_reservation_expired_total} (OPS-002). */
    private double expiredCount() {
        return meterRegistry.get("flashforge.reservation.expired").counter().count();
    }

    private UUID reserve(UUID product, UUID campaign, int quantity) {
        HttpResponse<String> response = customer.post(PATH, "{\"campaignId\":\"" + campaign
                + "\",\"items\":[{\"productId\":\"" + product + "\",\"quantity\":" + quantity + "}]}",
                "Idempotency-Key", "key-" + (++keys));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return UUID.fromString(JSON.readTree(response.body()).get("reservationId").asString());
    }

    private void expireInThePast(UUID reservationId) {
        expireInThePast(reservationId, "1 second");
    }

    /** Moves {@code expires_at} into the past, relative to the database clock (ADR-009). */
    private void expireInThePast(UUID reservationId, String ago) {
        jdbcClient.sql("UPDATE reservations SET expires_at = clock_timestamp() - CAST(:ago AS interval) WHERE id = :id")
                .param("ago", ago).param("id", reservationId).update();
    }

    private String status(UUID reservationId) {
        return jdbcClient.sql("SELECT status FROM reservations WHERE id = :id").param("id", reservationId)
                .query(String.class).single();
    }

    private String updatedAt(UUID reservationId) {
        return jdbcClient.sql("SELECT updated_at::text FROM reservations WHERE id = :id").param("id", reservationId)
                .query(String.class).single();
    }

    private long expiredEvents() {
        return jdbcClient.sql("SELECT count(*) FROM outbox_events WHERE event_type = 'ReservationExpired'")
                .query(Long.class).single();
    }

    private long count(String table) {
        return jdbcClient.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }

    /**
     * The single {@code ReservationExpired} event of the reservation: aggregate, catalog payload (exactly
     * {@code reservationId}, {@code productId}, {@code quantity}), and O-18 as written by T3: {@code PENDING},
     * unattempted, unleased, unprocessed (no dispatcher round runs in these tests).
     */
    private void assertExpiredEvent(UUID reservationId, UUID product, int quantity) {
        Map<String, Object> event = jdbcClient.sql("""
                        SELECT aggregate_type, schema_version, status, attempt_count, correlation_id,
                               locked_by, locked_until, processed_at, payload::text AS payload
                          FROM outbox_events WHERE aggregate_id = :id AND event_type = 'ReservationExpired'
                        """).param("id", reservationId).query().singleRow();
        assertThat(event).containsEntry("aggregate_type", "RESERVATION")
                .containsEntry("schema_version", 1)
                .containsEntry("status", "PENDING")
                .containsEntry("attempt_count", 0)
                .containsEntry("locked_by", null)
                .containsEntry("locked_until", null)
                .containsEntry("processed_at", null);
        assertThat(event.get("correlation_id")).isNotNull();
        JsonNode payload = JSON.readTree((String) event.get("payload"));
        assertThat(payload.propertyNames()).containsExactlyInAnyOrder("reservationId", "productId", "quantity");
        assertThat(payload.get("reservationId").asString()).isEqualTo(reservationId.toString());
        assertThat(payload.get("productId").asString()).isEqualTo(product.toString());
        assertThat(payload.get("quantity").isInt()).isTrue();
        assertThat(payload.get("quantity").asInt()).isEqualTo(quantity);
    }

    private void assertInvariants() {
        invariantAssertions.assertNoInventoryRowViolatesStockBounds();
        invariantAssertions.assertReservedQuantityMatchesHoldingReservations();
        invariantAssertions.assertQuotaHeldMatchesHoldingReservations();
        invariantAssertions.assertEveryReservationHasExactlyOneCreatedEvent();
        invariantAssertions.assertEveryExpiredReservationHasExactlyOneExpiredEvent();
    }
}
