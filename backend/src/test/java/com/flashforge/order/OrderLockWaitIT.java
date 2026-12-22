package com.flashforge.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.flashforge.reservation.application.ReservationExpiryWorker;
import com.flashforge.reservation.application.ReservationTransitions;
import com.flashforge.support.ApiClient;
import com.flashforge.support.InvariantAssertions.StockSnapshot;
import com.flashforge.support.PostgresIntegrationTest;
import com.flashforge.support.WorkerThread;

import tools.jackson.databind.json.JsonMapper;

/**
 * ORD-001 with deterministic lock waits ({@code Architecture.md} §6.2, ADR-009, {@code TestingStrategy.md} §3.4).
 * A second connection holds a row lock, the order request is confirmed to be waiting for it in
 * {@code pg_stat_activity}, and the database clock is polled; no sleeps decide the outcome.
 *
 * <ul>
 *   <li>L-07: the reservation expires while the order waits for its lock, and the lock holder leaves the row
 *       unchanged: the order must decide after the lock with {@code clock_timestamp()} and refuse.</li>
 *   <li>L-08: the control case: the lock is released before the expiry and the order is made.</li>
 *   <li>The two orderings of the order-expiry race: the expiry (T3) holds the lock first, or the order (T2) holds
 *       it while the expiry worker scans.</li>
 * </ul>
 *
 * <p>The HTTP pool's {@code lock_timeout} is raised to 10 s here, as §3.4 prescribes for L-07, so that a slow
 * machine cannot turn a lock wait of about a second into {@code 55P03}; everything else is as in production.
 */
@TestPropertySource(properties = "flashforge.datasource.http.connection-init-sql="
        + "SET lock_timeout = '10s'; SET statement_timeout = '5s'; SET idle_in_transaction_session_timeout = '30s'")
class OrderLockWaitIT extends PostgresIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PATH = "/api/v1/orders";
    private static final String RESERVATIONS = "/api/v1/reservations";
    private static final String PASSWORD = "customer-test-password";
    private static final BigDecimal SALE_PRICE = new BigDecimal("99.90");
    private static final long TIMEOUT_SECONDS = 30;
    /** Any statement on the reservation row: the lock of step 2, or an UPDATE if the design were wrong. */
    private static final String RESERVATION_LOCK = "%reservations%";
    private static final String ORDER_ITEM_INSERT = "%INSERT INTO order_items%";

    @LocalServerPort
    private int port;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ReservationExpiryWorker worker;

    @Autowired
    private ReservationTransitions transitions;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    @Qualifier("workerTaskScheduler")
    private ThreadPoolTaskScheduler workerTaskScheduler;

    private ApiClient customer;
    private UUID productId;
    private UUID campaignId;
    private int keys;

    @BeforeEach
    void setUp() {
        testData.createUser("customer@example.test", "CUSTOMER", PASSWORD);
        customer = new ApiClient(port).login("customer@example.test", PASSWORD);
        productId = testData.createProductWithStock(5);
        campaignId = testData.createActiveCampaign(productId, SALE_PRICE);
    }

    @AfterEach
    void closeClient() {
        customer.close();
    }

    /**
     * L-07 (TestingStrategy.md §3.4): the reservation expires one second after the fixture on the database clock.
     * Connection A locks the row ({@code FOR UPDATE}) and does not change it; request B waits for the lock; the
     * database clock passes {@code expires_at}; A rolls back. B gets {@code 409 RESERVATION_EXPIRED}, and there is
     * no order, attempt, {@code OrderCreated} event or idempotency record; the reservation stays {@code ACTIVE}
     * until the expiry worker expires it. Repeated: it must never be flaky (TEST-004 asks for 50 runs later).
     */
    @RepeatedTest(20)
    void l07TheReservationExpiresWhileTheOrderWaitsForItsLock() throws Exception {
        UUID reservationId = reserve();
        jdbcClient.sql("UPDATE reservations SET expires_at = clock_timestamp() + interval '1 second' WHERE id = :id")
                .param("id", reservationId).update();

        CompletableFuture<HttpResponse<String>> request;
        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            execute(holder, "SELECT id FROM reservations WHERE id = ? FOR UPDATE", reservationId);

            request = CompletableFuture.supplyAsync(() -> order(reservationId));
            awaitOneSessionWaitingForALock(RESERVATION_LOCK);
            assertThat(expired(reservationId)).as("B must wait before the reservation expires").isFalse();
            await().atMost(Duration.ofSeconds(5)).pollInterval(Duration.ofMillis(10))
                    .until(() -> expired(reservationId));

            holder.rollback();
        }

        HttpResponse<String> response = request.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertProblem(response, 409, "RESERVATION_EXPIRED");
        assertNoOrderWritten();
        assertThat(reservationStatus(reservationId)).isEqualTo("ACTIVE");

        assertThat(WorkerThread.call(workerTaskScheduler, worker::runOnce)).isEqualTo(1);
        assertThat(reservationStatus(reservationId)).isEqualTo("EXPIRED");
        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(5, 0));
        assertInvariants();
    }

    /** L-08: as L-07, but A releases the lock long before the expiry: B makes the order ({@code 201}). */
    @Test
    void l08TheOrderIsMadeWhenTheLockIsReleasedInTime() throws Exception {
        UUID reservationId = reserve();

        CompletableFuture<HttpResponse<String>> request;
        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            execute(holder, "SELECT id FROM reservations WHERE id = ? FOR UPDATE", reservationId);

            request = CompletableFuture.supplyAsync(() -> order(reservationId));
            awaitOneSessionWaitingForALock(RESERVATION_LOCK);

            holder.rollback();
        }

        HttpResponse<String> response = request.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        assertThat(reservationStatus(reservationId)).isEqualTo("PAYMENT_PENDING");
        assertThat(count("orders")).isEqualTo(1);
        assertInvariants();
    }

    /**
     * Race, expiry first: a T3 transaction (the real {@code ReservationTransitions.expire}, on a worker thread) has
     * expired the reservation and still holds its lock; the order waits for it. After T3 commits, the order reads
     * {@code EXPIRED} and gets {@code 409 RESERVATION_NOT_ACTIVE} (not {@code RESERVATION_EXPIRED}: the status
     * read after the lock decides). The stock is released once; no order.
     */
    @Test
    void whenTheExpiryHoldsTheLockFirstTheOrderIsRefused() throws Exception {
        UUID reservationId = reserve();
        jdbcClient.sql("UPDATE reservations SET expires_at = clock_timestamp() - interval '1 second' WHERE id = :id")
                .param("id", reservationId).update();
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        CountDownLatch expiredUncommitted = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);

        Future<Boolean> expiry = WorkerThread.submit(workerTaskScheduler, () -> transaction.execute(status -> {
            boolean expired = transitions.expire(reservationId);
            expiredUncommitted.countDown();
            awaitLatch(commit);
            return expired;
        }));
        CompletableFuture<HttpResponse<String>> request;
        try {
            assertThat(expiredUncommitted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
            request = CompletableFuture.supplyAsync(() -> order(reservationId));
            awaitOneSessionWaitingForALock(RESERVATION_LOCK);
        } finally {
            commit.countDown();
        }

        assertThat(WorkerThread.await(expiry, TIMEOUT_SECONDS)).isTrue();
        assertProblem(request.get(TIMEOUT_SECONDS, TimeUnit.SECONDS), 409, "RESERVATION_NOT_ACTIVE");
        assertThat(reservationStatus(reservationId)).isEqualTo("EXPIRED");
        assertNoOrderWritten();
        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(5, 0));
        assertInvariants();
    }

    /**
     * Race, order first: the order has passed its guard (the reservation is {@code PAYMENT_PENDING} in its open
     * transaction) and is held up inside T2 by a lock on the product row (the {@code order_items} foreign key
     * check waits for it). Meanwhile the reservation's time runs out on the database clock, so its committed row is
     * {@code ACTIVE} and due; an expiry worker round passes it over ({@code SKIP LOCKED}) and expires nothing. The
     * order then commits ({@code 201}); a later round finds nothing to expire either. The stock stays reserved.
     */
    @Test
    void whenTheOrderHoldsTheLockFirstTheExpiryWorkerPassesItOver() throws Exception {
        UUID reservationId = reserve();
        jdbcClient.sql("UPDATE reservations SET expires_at = clock_timestamp() + interval '1 second' WHERE id = :id")
                .param("id", reservationId).update();

        CompletableFuture<HttpResponse<String>> request;
        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            execute(holder, "SELECT id FROM products WHERE id = ? FOR UPDATE", productId);

            request = CompletableFuture.supplyAsync(() -> order(reservationId));
            awaitOneSessionWaitingForALock(ORDER_ITEM_INSERT);
            await().atMost(Duration.ofSeconds(5)).pollInterval(Duration.ofMillis(10))
                    .until(() -> expired(reservationId));
            assertThat(reservationStatus(reservationId)).as("committed status").isEqualTo("ACTIVE");

            assertThat(WorkerThread.call(workerTaskScheduler, worker::runOnce)).isZero();

            holder.rollback();
        }

        HttpResponse<String> response = request.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        assertThat(WorkerThread.call(workerTaskScheduler, worker::runOnce)).isZero();
        assertThat(reservationStatus(reservationId)).isEqualTo("PAYMENT_PENDING");
        assertThat(count("outbox_events WHERE event_type = 'ReservationExpired'")).isZero();
        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(5, 1));
        assertInvariants();
    }

    private UUID reserve() {
        HttpResponse<String> response = customer.post(RESERVATIONS, "{\"campaignId\":\"" + campaignId
                + "\",\"items\":[{\"productId\":\"" + productId + "\",\"quantity\":1}]}", "Idempotency-Key",
                "reservation-" + (++keys));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return UUID.fromString(JSON.readTree(response.body()).get("reservationId").asString());
    }

    private HttpResponse<String> order(UUID reservationId) {
        return customer.post(PATH, "{\"reservationId\":\"" + reservationId + "\"}", "Idempotency-Key",
                "order-" + reservationId);
    }

    /**
     * Waits until exactly one session of this database waits for a lock in a statement matching
     * {@code queryPattern} (SQL {@code LIKE}). Pooled HTTP connections cannot carry a per-request
     * {@code application_name}, so the waiting statement is recognised by its text.
     */
    private void awaitOneSessionWaitingForALock(String queryPattern) {
        await().atMost(Duration.ofSeconds(5)).pollInterval(Duration.ofMillis(5))
                .until(() -> jdbcClient.sql("""
                                SELECT count(*) FROM pg_stat_activity
                                 WHERE datname = current_database() AND wait_event_type = 'Lock'
                                   AND query LIKE :pattern
                                """).param("pattern", queryPattern).query(Long.class).single() == 1);
    }

    /** A plain read on another connection: it does not wait for the row lock. */
    private boolean expired(UUID reservationId) {
        return jdbcClient.sql("SELECT clock_timestamp() > expires_at FROM reservations WHERE id = :id")
                .param("id", reservationId).query(Boolean.class).single();
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            assertThat(latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    private static void execute(Connection connection, String sql, Object... parameters) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                statement.setObject(i + 1, parameters[i]);
            }
            statement.execute();
        }
    }

    private String reservationStatus(UUID reservationId) {
        return jdbcClient.sql("SELECT status FROM reservations WHERE id = :id").param("id", reservationId)
                .query(String.class).single();
    }

    private long count(String tableAndCondition) {
        return jdbcClient.sql("SELECT count(*) FROM " + tableAndCondition).query(Long.class).single();
    }

    private void assertNoOrderWritten() {
        assertThat(count("orders")).isZero();
        assertThat(count("order_items")).isZero();
        assertThat(count("payment_attempts")).isZero();
        assertThat(count("outbox_events WHERE event_type = 'OrderCreated'")).isZero();
        assertThat(count("idempotency_records WHERE scope = 'CREATE_ORDER'")).isZero();
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.body()).contains("\"code\":\"" + code + "\"");
    }

    private void assertInvariants() {
        invariantAssertions.assertNoInventoryRowViolatesStockBounds();
        invariantAssertions.assertReservedQuantityMatchesHoldingReservations();
        invariantAssertions.assertEveryReservationHasExactlyOneCreatedEvent();
        invariantAssertions.assertEveryExpiredReservationHasExactlyOneExpiredEvent();
        invariantAssertions.assertReservationOrderAndPaymentStatesAgree();
        invariantAssertions.assertEveryOrderMatchesItsReservationAttemptAndEvent();
    }
}
