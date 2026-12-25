package com.flashforge.chaos;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;

import com.flashforge.payment.ReconciliationTestSupport;
import com.flashforge.reservation.application.ReservationExpiryWorker;
import com.flashforge.support.DatabaseChaos;
import com.flashforge.support.WorkerThread;
import com.zaxxer.hikari.HikariDataSource;

import io.micrometer.core.instrument.Counter;

/**
 * Shared set-up of the database chaos tests (TEST-009): a {@link DatabaseChaos} per test, closed (outage ended, gate
 * removed, the pools reconnected) even when the test fails, the fixtures of the payment and recovery tests, and an
 * {@code ACTIVE} reservation as T1 leaves it.
 */
abstract class ChaosTestSupport extends ReconciliationTestSupport {

    @Autowired
    private JdbcConnectionDetails connectionDetails;

    @Autowired
    protected ReservationExpiryWorker expiryWorker;

    @Autowired
    @Qualifier("httpDataSource")
    private HikariDataSource httpPool;

    @Autowired
    @Qualifier("workerDataSource")
    private HikariDataSource workerPool;

    @Autowired
    @Qualifier("simulatorDataSource")
    private HikariDataSource simulatorPool;

    protected DatabaseChaos chaosDb;

    @BeforeEach
    void openDatabaseChaos() {
        chaosDb = DatabaseChaos.open(connectionDetails);
    }

    /** Runs before the superclass clean-ups, which need the database. */
    @AfterEach
    void closeDatabaseChaos() {
        if (chaosDb == null) {
            return;
        }
        try {
            if (chaosDb.inOutage()) {
                databaseBack();
            }
        } finally {
            chaosDb.close();
        }
    }

    /**
     * The outage of {@link DatabaseChaos#startOutage()}, with the application's pools told that their connections are
     * gone (soft eviction) before the sessions are killed. Without it, a pooled connection used less than 500 ms
     * before is handed out unchecked (Hikari's alive-bypass window) and its request fails on the dead connection
     * instead of waiting for a new one; which of the two happens would depend on timing. With it, every database
     * access during the outage needs a new connection and fails after the pool's connection timeout, as every access
     * after the first moments of a real outage does. The pools are first left to finish filling up: a connection
     * still being opened in the background could otherwise slip in after the eviction and survive the outage.
     */
    protected void databaseDown() {
        awaitPoolsFilled("the application's connection pools filled up");
        chaosDb.refuseConnections();
        startedPools().forEach(pool -> pool.getHikariPoolMXBean().softEvictConnections());
        chaosDb.killOtherSessions();
    }

    /**
     * Ends the outage and waits until every pool of the application has reconnected to its full size: the recovery
     * the test then relies on. Hikari keeps trying to connect during an outage, with a back-off of up to half the
     * connection timeout, so this takes about a second.
     */
    protected void databaseBack() {
        chaosDb.endOutage();
        awaitPoolsFilled("the application's connection pools reconnected");
    }

    /** Every started pool holds its minimum number of connections, so none is being opened in the background. */
    private void awaitPoolsFilled(String condition) {
        Awaitility.await(condition).atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(20))
                .until(() -> startedPools().stream()
                        .allMatch(pool -> pool.getHikariPoolMXBean().getTotalConnections() >= pool.getMinimumIdle()));
    }

    /** The pools that have connected at least once; a pool starts on its first use (the simulator's, for one). */
    private List<HikariDataSource> startedPools() {
        return List.of(httpPool, workerPool, simulatorPool).stream()
                .filter(pool -> pool.getHikariPoolMXBean() != null).toList();
    }

    /**
     * An {@code ACTIVE} reservation of {@code quantity} units of a new product ({@link #STOCK} on hand), written as
     * T1 leaves it (stock reserved, the customer's quota held, its {@code ReservationCreated} event processed), whose
     * time ran out a second ago on the database clock.
     */
    protected DueReservation dueReservation(int quantity) {
        UUID productId = testData.createProductWithStock(STOCK);
        UUID campaignId = testData.createActiveCampaign(productId, UNIT_PRICE);
        UUID customerId = testData.createUser();
        UUID reservationId = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO reservations (id, customer_id, campaign_id, status, expires_at)
                        VALUES (:id, :customerId, :campaignId, 'ACTIVE', clock_timestamp() - interval '1 second')
                        """)
                .param("id", reservationId).param("customerId", customerId).param("campaignId", campaignId).update();
        jdbcClient.sql("""
                        INSERT INTO reservation_items (id, reservation_id, product_id, quantity, unit_price, currency)
                        VALUES (gen_random_uuid(), :reservationId, :productId, :quantity, :unitPrice, 'TRY')
                        """)
                .param("reservationId", reservationId).param("productId", productId).param("quantity", quantity)
                .param("unitPrice", UNIT_PRICE).update();
        int reserved = jdbcClient.sql("""
                        UPDATE inventory SET reserved_quantity = reserved_quantity + :quantity
                         WHERE product_id = :productId AND on_hand_quantity - reserved_quantity >= :quantity
                        """)
                .param("productId", productId).param("quantity", quantity).update();
        assertThat(reserved).as("fixture stock").isEqualTo(1);
        testData.holdQuota(campaignId, productId, customerId, quantity);
        jdbcClient.sql("""
                        INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, schema_version, payload,
                                                   status, attempt_count, processed_at)
                        VALUES (gen_random_uuid(), 'RESERVATION', :reservationId, 'ReservationCreated', 1, '{}'::jsonb,
                                'PROCESSED', 1, clock_timestamp())
                        """)
                .param("reservationId", reservationId).update();
        return new DueReservation(reservationId, productId, campaignId, customerId, quantity);
    }

    protected int runExpiry() {
        return WorkerThread.call(workerTaskScheduler, expiryWorker::runOnce);
    }

    protected long expiredEvents(UUID reservationId) {
        return jdbcClient.sql("""
                        SELECT count(*) FROM outbox_events
                         WHERE aggregate_id = :id AND event_type = 'ReservationExpired'
                        """).param("id", reservationId).query(Long.class).single();
    }

    /** {@code flashforge_reservation_expiry_runs_total{result}}. */
    protected double expiryRuns(String result) {
        Counter counter = meterRegistry.find("flashforge.reservation.expiry.runs").tag("result", result).counter();
        return counter == null ? 0 : counter.count();
    }

    /** Every invariant of {@code TestingStrategy.md} §3.1, the outbox ones of T1 and T3 included. */
    protected void assertAllInvariants() {
        invariantAssertions.assertAllStateInvariants();
        invariantAssertions.assertEveryReservationHasExactlyOneCreatedEvent();
        invariantAssertions.assertEveryExpiredReservationHasExactlyOneExpiredEvent();
    }

    /** A reservation of the {@link #dueReservation} fixture. */
    protected record DueReservation(UUID reservationId, UUID productId, UUID campaignId, UUID customerId,
            int quantity) {
    }
}
