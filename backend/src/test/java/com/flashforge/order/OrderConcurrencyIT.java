package com.flashforge.order;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import com.flashforge.reservation.application.ReservationExpiryWorker;
import com.flashforge.support.ApiClient;
import com.flashforge.support.PostgresIntegrationTest;
import com.flashforge.support.WorkerThread;

import tools.jackson.databind.json.JsonMapper;

/**
 * ORD-001 under concurrency against a real PostgreSQL: the order racing the expiry worker (L-04) and several
 * requests for the same reservation at once (same key: one effect, replays; different keys: one order). Both sides
 * start together behind a gate; results are checked against invariants that hold for every interleaving. Worker
 * rounds run on worker scheduler threads, so they use the worker pool as in production. The deterministic lock
 * orderings are in {@link OrderLockWaitIT}.
 */
class OrderConcurrencyIT extends PostgresIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(OrderConcurrencyIT.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PATH = "/api/v1/orders";
    private static final String RESERVATIONS = "/api/v1/reservations";
    private static final String PASSWORD = "customer-test-password";
    private static final BigDecimal SALE_PRICE = new BigDecimal("99.90");
    private static final long TIMEOUT_SECONDS = 60;
    /** TestingStrategy.md §3.4: L-04 runs at least 200 times. */
    private static final int L04_ATTEMPTS = 200;

    @LocalServerPort
    private int port;

    @Autowired
    private ReservationExpiryWorker worker;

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
        productId = testData.createProductWithStock(L04_ATTEMPTS + 10);
        campaignId = testData.createActiveCampaign(productId, SALE_PRICE);
    }

    @AfterEach
    void closeClient() {
        customer.close();
    }

    /**
     * L-04: an order and an expiry worker round start together on a reservation whose time runs out around that
     * moment ({@code expires_at} from 10 ms in the past to 30 ms in the future of the database clock), 200 times.
     * After the race one more worker round settles a reservation that nobody changed (the order came too late and
     * the round too early). Every time there is exactly one winner: either the order ({@code 201}, reservation
     * {@code PAYMENT_PENDING}, order and attempt, stock still reserved, no {@code ReservationExpired}) or the expiry
     * ({@code 409}, reservation {@code EXPIRED}, no order, stock released once, one {@code ReservationExpired}).
     */
    @Test
    void l04TheOrderAndTheExpiryNeverBothWin() throws Exception {
        Map<String, Integer> outcomes = new TreeMap<>();
        for (int attempt = 0; attempt < L04_ATTEMPTS; attempt++) {
            UUID reservationId = reserve();
            long offsetMillis = attempt % 41 - 10;
            jdbcClient.sql("""
                            UPDATE reservations SET expires_at = clock_timestamp() + :offset * interval '1 millisecond'
                             WHERE id = :id
                            """).param("offset", offsetMillis).param("id", reservationId).update();
            String key = "order-" + (++keys);

            List<Object> results = runTogether(List.of(worker::runOnce), List.of(() -> order(key, reservationId)));

            int expiredInRace = (Integer) results.get(0);
            @SuppressWarnings("unchecked")
            HttpResponse<String> response = (HttpResponse<String>) results.get(1);
            int settled = WorkerThread.call(workerTaskScheduler, worker::runOnce);
            assertThat(response.statusCode()).as(response.body()).isIn(201, 409);
            String outcome = response.statusCode() == 201 ? "201"
                    : JSON.readTree(response.body()).get("code").asString();
            outcomes.merge(outcome + (expiredInRace == 1 ? " / worker expired in race" : " / worker idle in race")
                    + (settled == 1 ? " / settled after" : ""), 1, Integer::sum);

            String status = reservationStatus(reservationId);
            long orders = count("orders WHERE reservation_id = '" + reservationId + "'");
            long expiredEvents = count("outbox_events WHERE event_type = 'ReservationExpired' AND aggregate_id = '"
                    + reservationId + "'");
            if (response.statusCode() == 201) {
                assertThat(status).isEqualTo("PAYMENT_PENDING");
                assertThat(orders).isEqualTo(1);
                assertThat(expiredEvents).isZero();
                assertThat(expiredInRace + settled).isZero();
            } else {
                assertThat(outcome).isIn("RESERVATION_NOT_ACTIVE", "RESERVATION_EXPIRED");
                assertThat(status).isEqualTo("EXPIRED");
                assertThat(orders).isZero();
                assertThat(expiredEvents).isEqualTo(1);
                assertThat(expiredInRace + settled).isEqualTo(1);
            }
            assertInvariants();
        }
        long ordered = count("reservations WHERE status = 'PAYMENT_PENDING'");
        long expired = count("reservations WHERE status = 'EXPIRED'");
        assertThat(ordered + expired).isEqualTo(L04_ATTEMPTS);
        assertThat(invariantAssertions.stockOf(productId).reserved()).isEqualTo(ordered);
        log.info("L-04: {} attempts, {} orders, {} expiries; outcomes {}", L04_ATTEMPTS, ordered, expired, outcomes);
    }

    /**
     * I-06 for orders: the same key and body sent concurrently produce exactly one order; every other request waits
     * for the first one's claim and receives its response as a replay.
     */
    @Test
    void concurrentRequestsWithTheSameKeyHaveOneEffect() throws Exception {
        UUID reservationId = reserve();
        int requests = 10;

        List<Object> responses = runTogether(List.of(),
                java.util.Collections.nCopies(requests, () -> order("same-key", reservationId)));

        List<HttpResponse<String>> typed = typed(responses);
        assertThat(typed).allSatisfy(response -> assertThat(response.statusCode()).as(response.body())
                .isEqualTo(201));
        assertThat(typed).filteredOn(response -> response.headers().firstValue("Idempotent-Replayed").isPresent())
                .hasSize(requests - 1);
        assertThat(typed).extracting(HttpResponse::body).containsOnly(typed.getFirst().body());
        assertThat(count("orders")).isEqualTo(1);
        assertThat(count("payment_attempts")).isEqualTo(1);
        assertThat(count("outbox_events WHERE event_type = 'OrderCreated'")).isEqualTo(1);
        assertInvariants();
    }

    /**
     * A double submit with different keys: requests for the same reservation queue on its row lock; the first
     * makes the order, every other one then reads {@code PAYMENT_PENDING} and gets
     * {@code 409 RESERVATION_NOT_ACTIVE}. One order, one attempt, one event.
     */
    @Test
    void concurrentRequestsWithDifferentKeysMakeOneOrder() throws Exception {
        UUID reservationId = reserve();
        int requests = 10;
        List<Callable<?>> calls = new ArrayList<>();
        for (int i = 0; i < requests; i++) {
            String key = "key-" + i;
            calls.add(() -> order(key, reservationId));
        }

        List<HttpResponse<String>> responses = typed(runTogether(List.of(), calls));

        assertThat(responses).filteredOn(response -> response.statusCode() == 201).hasSize(1);
        assertThat(responses).filteredOn(response -> response.statusCode() == 409)
                .hasSize(requests - 1)
                .allSatisfy(response -> assertThat(response.body()).contains("\"code\":\"RESERVATION_NOT_ACTIVE\""));
        assertThat(count("orders")).isEqualTo(1);
        assertThat(count("payment_attempts")).isEqualTo(1);
        assertThat(count("idempotency_records WHERE scope = 'CREATE_ORDER'")).isEqualTo(1);
        assertInvariants();
    }

    private UUID reserve() {
        HttpResponse<String> response = customer.post(RESERVATIONS, "{\"campaignId\":\"" + campaignId
                + "\",\"items\":[{\"productId\":\"" + productId + "\",\"quantity\":1}]}", "Idempotency-Key",
                "reservation-" + (++keys));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return UUID.fromString(JSON.readTree(response.body()).get("reservationId").asString());
    }

    private HttpResponse<String> order(String key, UUID reservationId) {
        return customer.post(PATH, "{\"reservationId\":\"" + reservationId + "\"}", "Idempotency-Key", key);
    }

    @SuppressWarnings("unchecked")
    private static List<HttpResponse<String>> typed(List<Object> responses) {
        return responses.stream().map(response -> (HttpResponse<String>) response).toList();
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

    private String reservationStatus(UUID reservationId) {
        return jdbcClient.sql("SELECT status FROM reservations WHERE id = :id").param("id", reservationId)
                .query(String.class).single();
    }

    private long count(String tableAndCondition) {
        return jdbcClient.sql("SELECT count(*) FROM " + tableAndCondition).query(Long.class).single();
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
