package com.flashforge.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import com.flashforge.reservation.application.ReservationExpiryWorker;
import com.flashforge.support.ApiClient;
import com.flashforge.support.InvariantAssertions.StockSnapshot;
import com.flashforge.support.PostgresIntegrationTest;
import com.flashforge.support.WorkerThread;

import tools.jackson.databind.json.JsonMapper;

/**
 * RES-004 under concurrency against a real PostgreSQL: two expiry workers on the same reservations (L-11) and an
 * expiry racing a new reservation for the same, fully reserved stock (L-12). Both sides start together behind a
 * gate; results are checked against invariants that hold for every interleaving. Worker rounds run on worker
 * scheduler threads, so they use the worker pool as in production.
 */
class ReservationExpiryConcurrencyIT extends PostgresIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(ReservationExpiryConcurrencyIT.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PATH = "/api/v1/reservations";
    private static final String PASSWORD = "customer-test-password";
    private static final BigDecimal SALE_PRICE = new BigDecimal("99.90");
    private static final long TIMEOUT_SECONDS = 60;

    @LocalServerPort
    private int port;

    @Autowired
    private ReservationExpiryWorker worker;

    @Autowired
    @Qualifier("workerTaskScheduler")
    private ThreadPoolTaskScheduler workerTaskScheduler;

    private ApiClient customer;
    private int keys;

    @BeforeEach
    void logIn() {
        testData.createUser("customer@example.test", "CUSTOMER", PASSWORD);
        customer = new ApiClient(port).login("customer@example.test", PASSWORD);
    }

    @AfterEach
    void closeClient() {
        customer.close();
    }

    /**
     * L-11: two worker rounds start at the same moment on the same 60 expired reservations. Together they expire
     * each reservation exactly once ({@code SKIP LOCKED} + one transaction per reservation): one event each, the
     * stock released once.
     */
    @RepeatedTest(3)
    void l11TwoWorkersExpireEachReservationExactlyOnce() throws Exception {
        int reservations = 60;
        UUID productId = testData.createProductWithStock(reservations);
        UUID campaignId = testData.createActiveCampaign(productId, SALE_PRICE);
        for (int i = 0; i < reservations; i++) {
            reserve(productId, campaignId);
        }
        jdbcClient.sql("UPDATE reservations SET expires_at = clock_timestamp() - interval '1 second'").update();

        List<Object> expired = runTogether(List.of(worker::runOnce, worker::runOnce), List.of());

        log.info("L-11: the two rounds expired {} and {} reservations", expired.get(0), expired.get(1));
        assertThat((Integer) expired.get(0) + (Integer) expired.get(1)).isEqualTo(reservations);
        assertThat(jdbcClient.sql("SELECT count(*) FROM reservations WHERE status = 'EXPIRED'").query(Long.class)
                .single()).isEqualTo(reservations);
        assertThat(jdbcClient.sql("SELECT count(*) FROM outbox_events WHERE event_type = 'ReservationExpired'")
                .query(Long.class).single()).isEqualTo(reservations);
        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(reservations, 0));
        assertInvariants();
    }

    /**
     * L-12: the product's whole stock is held by a reservation whose time has run out. A worker round and a new
     * reservation for the same stock start together, 20 times. Every time the outcome is consistent: the new
     * request gets {@code 201} (the expiry committed first) or {@code 409 INSUFFICIENT_STOCK} (it came first), the
     * old reservation is expired exactly once, and the stock invariants hold.
     */
    @Test
    void l12ExpiryRacingANewReservationForTheSameStockIsAlwaysConsistent() throws Exception {
        int attempts = 20;
        int created = 0;
        for (int attempt = 0; attempt < attempts; attempt++) {
            UUID productId = testData.createProductWithStock(1);
            UUID campaignId = testData.createActiveCampaign(productId, SALE_PRICE);
            UUID held = reserve(productId, campaignId);
            jdbcClient.sql("UPDATE reservations SET expires_at = clock_timestamp() - interval '1 second' WHERE id = :id")
                    .param("id", held).update();
            String key = "key-" + (++keys);

            List<Object> results = runTogether(List.of(worker::runOnce),
                    List.of(() -> post(productId, campaignId, key)));

            assertThat(results.get(0)).isEqualTo(1);
            @SuppressWarnings("unchecked")
            HttpResponse<String> response = (HttpResponse<String>) results.get(1);
            assertThat(response.statusCode()).as(response.body()).isIn(201, 409);
            assertThat(jdbcClient.sql("SELECT status FROM reservations WHERE id = :id").param("id", held)
                    .query(String.class).single()).isEqualTo("EXPIRED");
            if (response.statusCode() == 201) {
                created++;
                assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(1, 1));
            } else {
                assertThat(response.body()).contains("\"code\":\"INSUFFICIENT_STOCK\"");
                assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(1, 0));
            }
            assertInvariants();
        }
        log.info("L-12: {} of {} new reservations got 201, the rest 409 INSUFFICIENT_STOCK", created, attempts);
    }

    private UUID reserve(UUID productId, UUID campaignId) {
        HttpResponse<String> response = post(productId, campaignId, "key-" + (++keys));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return UUID.fromString(JSON.readTree(response.body()).get("reservationId").asString());
    }

    private HttpResponse<String> post(UUID productId, UUID campaignId, String key) {
        return customer.post(PATH, "{\"campaignId\":\"" + campaignId + "\",\"items\":[{\"productId\":\"" + productId
                + "\",\"quantity\":1}]}", "Idempotency-Key", key);
    }

    /**
     * Starts every task behind one gate and returns the results in order: first the worker rounds, which run on
     * the worker scheduler as in production, then the client calls, each on its own virtual thread.
     */
    private List<Object> runTogether(List<Callable<?>> workerRounds, List<Callable<?>> clientCalls)
            throws Exception {
        int count = workerRounds.size() + clientCalls.size();
        CountDownLatch ready = new CountDownLatch(count);
        CountDownLatch gate = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>(count);
        try (ExecutorService clients = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                for (Callable<?> round : workerRounds) {
                    futures.add(WorkerThread.submit(workerTaskScheduler, behind(ready, gate, round)));
                }
                for (Callable<?> call : clientCalls) {
                    futures.add(clients.submit(behind(ready, gate, call)));
                }
                assertThat(ready.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).as("all tasks at the gate").isTrue();
            } finally {
                gate.countDown();
            }
            List<Object> results = new ArrayList<>(count);
            for (Future<?> future : futures) {
                results.add(WorkerThread.await(future, TIMEOUT_SECONDS));
            }
            return results;
        }
    }

    private static Callable<Object> behind(CountDownLatch ready, CountDownLatch gate, Callable<?> task) {
        return () -> {
            ready.countDown();
            assertThat(gate.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
            return task.call();
        };
    }

    private void assertInvariants() {
        invariantAssertions.assertNoInventoryRowViolatesStockBounds();
        invariantAssertions.assertReservedQuantityMatchesHoldingReservations();
        invariantAssertions.assertQuotaHeldMatchesHoldingReservations();
        invariantAssertions.assertEveryReservationHasExactlyOneCreatedEvent();
        invariantAssertions.assertEveryExpiredReservationHasExactlyOneExpiredEvent();
    }
}
