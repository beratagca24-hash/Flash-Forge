package com.flashforge.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.flashforge.support.ApiClient;
import com.flashforge.support.PostgresIntegrationTest;

/**
 * RES-001 under concurrency, through the HTTP API and a real PostgreSQL: same-key requests in flight (I-06,
 * I-07) and many customers competing for scarce stock while every request is also sent twice (no overselling,
 * duplicates replay). Requests start together behind a gate; results are checked against invariants that hold
 * for any interleaving.
 */
class ReservationConcurrencyIT extends PostgresIntegrationTest {

    private static final String PATH = "/api/v1/reservations";
    private static final String PASSWORD = "customer-test-password";
    private static final BigDecimal SALE_PRICE = new BigDecimal("99.90");
    private static final long TIMEOUT_SECONDS = 60;

    @LocalServerPort
    private int port;

    @Autowired
    private DataSource dataSource;

    private final List<ApiClient> clients = new ArrayList<>();

    @AfterEach
    void closeClients() {
        clients.forEach(ApiClient::close);
        clients.clear();
    }

    /**
     * I-06: the same key and body sent concurrently produce exactly one reservation; every other request waits
     * for the first one's claim and receives its response as a replay.
     */
    @Test
    void i06ConcurrentRequestsWithTheSameKeyHaveOneEffect() throws Exception {
        UUID productId = testData.createProductWithStock(10);
        UUID campaignId = testData.createActiveCampaign(productId, SALE_PRICE);
        ApiClient customer = customer("i06@example.test");
        int requests = 10;

        List<HttpResponse<String>> responses = runTogether(requests,
                index -> () -> reserve(customer, "key-i06", campaignId, productId, 2));

        assertThat(responses).allSatisfy(response -> assertThat(response.statusCode()).isEqualTo(201));
        assertThat(responses).filteredOn(ReservationConcurrencyIT::isReplay).hasSize(requests - 1);
        assertThat(responses).extracting(HttpResponse::body).containsOnly(responses.getFirst().body());
        assertThat(count("reservations")).isEqualTo(1);
        assertThat(count("idempotency_records")).isEqualTo(1);
        assertThat(count("outbox_events")).isEqualTo(1);
        assertThat(invariantAssertions.stockOf(productId).reserved()).isEqualTo(2);
        invariantAssertions.assertReservedQuantityMatchesHoldingReservations();
        invariantAssertions.assertQuotaHeldMatchesHoldingReservations();
        invariantAssertions.assertEveryReservationHasExactlyOneCreatedEvent();
    }

    /**
     * I-07: request A claims the key and then waits for the inventory row; request B with the same key waits for
     * A's claim. A fails (the stock shrinks under it) and rolls back, claim included, so B is processed normally.
     * B carries a smaller quantity, which would be a key conflict had A's record survived.
     */
    @Test
    void i07WhenTheFirstRequestRollsBackTheWaitingOneIsProcessed() throws Exception {
        UUID productId = testData.createProductWithStock(5);
        UUID campaignId = testData.createActiveCampaign(productId, SALE_PRICE);
        ApiClient customer = customer("i07@example.test");

        CompletableFuture<HttpResponse<String>> first;
        CompletableFuture<HttpResponse<String>> second;
        try (Connection lockHolder = dataSource.getConnection()) {
            lockHolder.setAutoCommit(false);
            execute(lockHolder, "SELECT 1 FROM inventory WHERE product_id = ? FOR UPDATE", productId);

            first = CompletableFuture.supplyAsync(() -> reserve(customer, "key-i07", campaignId, productId, 5));
            awaitSessionsWaitingForALock(1);
            second = CompletableFuture.supplyAsync(() -> reserve(customer, "key-i07", campaignId, productId, 1));
            awaitSessionsWaitingForALock(2);

            execute(lockHolder, "UPDATE inventory SET on_hand_quantity = 4 WHERE product_id = ?", productId);
            lockHolder.commit();
        }

        HttpResponse<String> failed = first.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        HttpResponse<String> processed = second.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertThat(failed.statusCode()).as(failed.body()).isEqualTo(409);
        assertThat(failed.body()).contains("\"code\":\"INSUFFICIENT_STOCK\"");
        assertThat(processed.statusCode()).as(processed.body()).isEqualTo(201);
        assertThat(isReplay(processed)).isFalse();
        assertThat(count("reservations")).isEqualTo(1);
        assertThat(invariantAssertions.stockOf(productId).reserved()).isEqualTo(1);
        invariantAssertions.assertEveryReservationHasExactlyOneCreatedEvent();

        // The key now belongs to B's content: A's body is a different request.
        HttpResponse<String> firstAgain = reserve(customer, "key-i07", campaignId, productId, 5);
        assertThat(firstAgain.statusCode()).isEqualTo(409);
        assertThat(firstAgain.body()).contains("\"code\":\"IDEMPOTENCY_KEY_REUSED\"");
    }

    /**
     * Ten customers send six single-unit requests each for 20 units, and every request twice with the same key,
     * all at once (120 HTTP requests). Exactly 20 reservations succeed, stock is never oversold, and each key has
     * one outcome: either a reservation answered once and replayed once, or two refusals.
     */
    @RepeatedTest(3)
    void concurrentCustomersNeverOversellAndDuplicatesReplay() throws Exception {
        int stock = 20;
        int customers = 10;
        int keysPerCustomer = 6;
        UUID productId = testData.createProductWithStock(stock);
        UUID campaignId = testData.createActiveCampaign(productId, SALE_PRICE);
        List<ApiClient> buyers = new ArrayList<>();
        for (int i = 0; i < customers; i++) {
            buyers.add(customer("buyer-" + i + "@example.test"));
        }
        List<Attempt> attempts = new ArrayList<>();
        for (int c = 0; c < customers; c++) {
            for (int k = 0; k < keysPerCustomer; k++) {
                String key = "buyer-" + c + "-key-" + k;
                attempts.add(new Attempt(buyers.get(c), key));
                attempts.add(new Attempt(buyers.get(c), key));
            }
        }

        List<HttpResponse<String>> responses = runTogether(attempts.size(),
                index -> () -> reserve(attempts.get(index).client(), attempts.get(index).key(), campaignId,
                        productId, 1));

        // Keys are unique across customers, so the key alone groups the two copies of a request.
        Map<String, List<HttpResponse<String>>> byKey = new HashMap<>();
        for (int i = 0; i < attempts.size(); i++) {
            byKey.computeIfAbsent(attempts.get(i).key(), ignored -> new ArrayList<>()).add(responses.get(i));
        }
        int succeededKeys = 0;
        for (List<HttpResponse<String>> pair : byKey.values()) {
            Map<Integer, Long> statuses = pair.stream()
                    .collect(Collectors.groupingBy(HttpResponse::statusCode, Collectors.counting()));
            if (statuses.containsKey(201)) {
                assertThat(statuses).containsExactly(Map.entry(201, 2L));
                assertThat(pair).filteredOn(ReservationConcurrencyIT::isReplay).hasSize(1);
                assertThat(pair.get(0).body()).isEqualTo(pair.get(1).body());
                succeededKeys++;
            } else {
                assertThat(statuses).containsExactly(Map.entry(409, 2L));
                assertThat(pair).allSatisfy(response ->
                        assertThat(response.body()).contains("\"code\":\"INSUFFICIENT_STOCK\""));
            }
        }

        assertThat(succeededKeys).isEqualTo(stock);
        assertThat(count("reservations")).isEqualTo(stock);
        assertThat(count("idempotency_records")).isEqualTo(stock);
        assertThat(count("outbox_events")).isEqualTo(stock);
        assertThat(invariantAssertions.stockOf(productId).reserved()).isEqualTo(stock);
        invariantAssertions.assertNoInventoryRowViolatesStockBounds();
        invariantAssertions.assertReservedQuantityMatchesHoldingReservations();
        invariantAssertions.assertQuotaHeldMatchesHoldingReservations();
        invariantAssertions.assertEveryReservationHasExactlyOneCreatedEvent();
    }

    private ApiClient customer(String email) {
        testData.createUser(email, "CUSTOMER", PASSWORD);
        ApiClient client = new ApiClient(port).login(email, PASSWORD);
        clients.add(client);
        return client;
    }

    private static HttpResponse<String> reserve(ApiClient client, String key, UUID campaignId, UUID productId,
            int quantity) {
        return client.post(PATH, "{\"campaignId\":\"" + campaignId + "\",\"items\":[{\"productId\":\"" + productId
                + "\",\"quantity\":" + quantity + "}]}", "Idempotency-Key", key);
    }

    private static boolean isReplay(HttpResponse<String> response) {
        return response.headers().firstValue("Idempotent-Replayed").filter("true"::equals).isPresent();
    }

    /** Starts every request on its own virtual thread behind one gate and returns the responses in order. */
    private static List<HttpResponse<String>> runTogether(int count,
            IntFunction<Supplier<HttpResponse<String>>> request) throws Exception {
        CountDownLatch ready = new CountDownLatch(count);
        CountDownLatch gate = new CountDownLatch(1);
        List<Future<HttpResponse<String>>> futures = new ArrayList<>(count);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                for (int i = 0; i < count; i++) {
                    Supplier<HttpResponse<String>> call = request.apply(i);
                    futures.add(executor.submit(() -> {
                        ready.countDown();
                        gate.await();
                        return call.get();
                    }));
                }
                assertThat(ready.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).as("all requests at the gate").isTrue();
            } finally {
                gate.countDown();
            }
            List<HttpResponse<String>> responses = new ArrayList<>(count);
            for (Future<HttpResponse<String>> future : futures) {
                responses.add(future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            }
            return responses;
        }
    }

    /** The HTTP pool's lock_timeout is 2 s, so the holder must commit soon after the requests start waiting. */
    private void awaitSessionsWaitingForALock(int sessions) throws InterruptedException {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(1));
        while (Instant.now().isBefore(deadline)) {
            long waiting = jdbcClient.sql("""
                            SELECT count(*) FROM pg_stat_activity
                             WHERE datname = current_database() AND wait_event_type = 'Lock'
                            """).query(Long.class).single();
            if (waiting == sessions) {
                return;
            }
            Thread.sleep(5);
        }
        throw new AssertionError("Expected " + sessions + " sessions waiting for a lock");
    }

    private static void execute(Connection connection, String sql, Object... parameters) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                statement.setObject(i + 1, parameters[i]);
            }
            statement.execute();
        }
    }

    private long count(String table) {
        return jdbcClient.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }

    private record Attempt(ApiClient client, String key) {
    }
}
