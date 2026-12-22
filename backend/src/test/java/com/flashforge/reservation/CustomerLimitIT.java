package com.flashforge.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;
import java.util.function.Supplier;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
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
 * CAM-003: the per-customer campaign limit on {@code POST /reservations} (T1) and its release by expiry (T3), against
 * a real PostgreSQL. Q-01 (concurrent requests of one customer never add up beyond the limit, repeated, plus two
 * deterministic lock-wait cases), Q-02 for T3, Q-04 (the principal decides whose quota it is), the guard order of
 * {@code ApiSpecification.md} §4.5, rollback and replay (the quota is counted once, or not at all), offers without a
 * limit (the row is kept, CAM-003 decision) and a limit lowered below the holdings. The payment outcomes (Q-02 for
 * T5 and T7, Q-03 for T4) are {@code CustomerLimitPaymentIT}. Invariant 6 of {@code Architecture.md} §6.0 is
 * checked after every scenario.
 */
class CustomerLimitIT extends PostgresIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PATH = "/api/v1/reservations";
    private static final String PASSWORD = "customer-test-password";
    private static final BigDecimal SALE_PRICE = new BigDecimal("149.90");
    private static final long TIMEOUT_SECONDS = 60;
    private static final int LIMIT = 3;

    @LocalServerPort
    private int port;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ReservationExpiryWorker expiryWorker;

    @Autowired
    @Qualifier("workerTaskScheduler")
    private ThreadPoolTaskScheduler workerTaskScheduler;

    private final List<ApiClient> clients = new ArrayList<>();
    private UUID customerId;
    private ApiClient customer;
    private UUID productId;
    private UUID campaignId;

    @BeforeEach
    void setUp() {
        customerId = testData.createUser("customer@example.test", "CUSTOMER", PASSWORD);
        customer = login("customer@example.test");
        productId = testData.createProductWithStock(100);
        campaignId = testData.createActiveCampaign(productId, SALE_PRICE);
        testData.setCustomerLimit(campaignId, productId, LIMIT);
    }

    @AfterEach
    void closeClients() {
        clients.forEach(ApiClient::close);
        clients.clear();
    }

    /**
     * Q-01 (sequential part): reservations count up to the limit; one that would go beyond it is refused with
     * {@code 409 CUSTOMER_LIMIT_EXCEEDED} and leaves nothing behind (no reservation, stock, event or idempotency
     * record; the quota unchanged); a smaller one that still fits is accepted.
     */
    @Test
    void q01ReservationsCountUpToTheLimitAndNoFurther() {
        assertThat(reserve(customer, "key-1", 2).statusCode()).isEqualTo(201);

        assertProblem(reserve(customer, "key-2", 2), 409, "CUSTOMER_LIMIT_EXCEEDED");
        assertThat(count("reservations")).isEqualTo(1);
        assertThat(count("idempotency_records")).isEqualTo(1);
        assertThat(count("outbox_events")).isEqualTo(1);
        assertThat(invariantAssertions.stockOf(productId).reserved()).isEqualTo(2);
        assertThat(quota(customerId)).isEqualTo(2);

        assertThat(reserve(customer, "key-3", 1).statusCode()).isEqualTo(201);
        assertProblem(reserve(customer, "key-4", 1), 409, "CUSTOMER_LIMIT_EXCEEDED");

        assertThat(quota(customerId)).isEqualTo(LIMIT);
        assertThat(invariantAssertions.stockOf(productId).reserved()).isEqualTo(LIMIT);
        assertAllInvariants();
    }

    /**
     * {@code DatabaseDesign.md} §3.13: a quantity above the limit is refused before the upsert, so no row is created
     * for a customer who holds nothing. The limit belongs to one customer, one campaign and one product: another
     * customer, and the same product in another campaign, are not affected.
     */
    @Test
    void aQuantityAboveTheLimitIsRefusedAndTheLimitIsPerCustomerCampaignAndProduct() {
        assertProblem(reserve(customer, "key-too-many", LIMIT + 1), 409, "CUSTOMER_LIMIT_EXCEEDED");
        assertThat(count("customer_campaign_quotas")).isZero();

        assertThat(reserve(customer, "key-mine", LIMIT).statusCode()).isEqualTo(201);
        UUID otherId = testData.createUser("other@example.test", "CUSTOMER", PASSWORD);
        assertThat(reserve(login("other@example.test"), "key-theirs", LIMIT).statusCode()).isEqualTo(201);
        UUID otherCampaign = testData.createActiveCampaign(productId, SALE_PRICE);
        testData.setCustomerLimit(otherCampaign, productId, LIMIT);
        assertThat(reserve(customer, "key-other-campaign", otherCampaign, productId, LIMIT).statusCode())
                .isEqualTo(201);

        assertThat(quota(customerId)).isEqualTo(LIMIT);
        assertThat(quota(otherId)).isEqualTo(LIMIT);
        assertThat(invariantAssertions.quotaHeld(otherCampaign, productId, customerId)).isEqualTo(LIMIT);
        assertAllInvariants();
    }

    /**
     * Guard order ({@code ApiSpecification.md} §4.5, CAM-003): the quota row is locked before the inventory row
     * (lock order §8), so a request that breaks both the limit and the stock gets {@code CUSTOMER_LIMIT_EXCEEDED};
     * the campaign and product guards still come first.
     */
    @Test
    void theLimitIsCheckedAfterTheCampaignGuardsAndBeforeTheStock() {
        UUID scarce = testData.createProductWithStock(1);
        UUID scarceCampaign = testData.createActiveCampaign(scarce, SALE_PRICE);
        testData.setCustomerLimit(scarceCampaign, scarce, 1);

        assertProblem(reserve(customer, "key-both", scarceCampaign, scarce, 2), 409, "CUSTOMER_LIMIT_EXCEEDED");
        assertProblem(reserve(customer, "key-outsider", scarceCampaign, productId, LIMIT + 1), 409,
                "PRODUCT_NOT_IN_CAMPAIGN");
        jdbcClient.sql("UPDATE campaigns SET status = 'ENDED' WHERE id = :id").param("id", scarceCampaign).update();
        assertProblem(reserve(customer, "key-ended", scarceCampaign, scarce, 2), 409, "CAMPAIGN_NOT_ACTIVE");

        assertThat(count("reservations")).isZero();
        assertThat(count("customer_campaign_quotas")).isZero();
    }

    /**
     * Rollback of T1 rolls the quota back: a request refused for stock after its quota upsert (I-03 shape) and a
     * request that fails before commit (forced by a trigger, I-05 shape) leave the holdings unchanged.
     */
    @Test
    void aRolledBackReservationGivesItsQuotaBack() {
        assertThat(reserve(customer, "key-first", 1).statusCode()).isEqualTo(201);
        jdbcClient.sql("UPDATE inventory SET on_hand_quantity = 2 WHERE product_id = :id").param("id", productId)
                .update();

        assertProblem(reserve(customer, "key-no-stock", 2), 409, "INSUFFICIENT_STOCK");
        assertThat(quota(customerId)).isEqualTo(1);

        jdbcClient.sql("""
                CREATE FUNCTION fail_reservation_item_insert() RETURNS trigger LANGUAGE plpgsql
                AS $$ BEGIN RAISE EXCEPTION 'forced reservation failure'; END; $$
                """).update();
        jdbcClient.sql("""
                CREATE TRIGGER fail_reservation_item_insert BEFORE INSERT ON reservation_items
                FOR EACH ROW EXECUTE FUNCTION fail_reservation_item_insert()
                """).update();
        try {
            assertProblem(reserve(customer, "key-forced", 1), 500, "INTERNAL_ERROR");
        } finally {
            jdbcClient.sql("DROP TRIGGER fail_reservation_item_insert ON reservation_items").update();
            jdbcClient.sql("DROP FUNCTION fail_reservation_item_insert()").update();
        }

        assertThat(quota(customerId)).isEqualTo(1);
        assertThat(count("reservations")).isEqualTo(1);
        assertAllInvariants();
    }

    /** A replayed request (same key and body) is answered from the stored response and does not count again. */
    @Test
    void aReplayDoesNotCountTwice() {
        HttpResponse<String> first = reserve(customer, "key-replay", 2);
        HttpResponse<String> replayed = reserve(customer, "key-replay", 2);

        assertThat(first.statusCode()).isEqualTo(201);
        assertThat(replayed.statusCode()).isEqualTo(201);
        assertThat(replayed.headers().firstValue("Idempotent-Replayed")).hasValue("true");
        assertThat(quota(customerId)).isEqualTo(2);
        assertThat(reserve(customer, "key-last", 1).statusCode()).isEqualTo(201);
        assertAllInvariants();
    }

    /**
     * Q-04: a {@code customerId} in the body is ignored. The quota that counts — and that refuses — is the logged-in
     * customer's; the customer named in the body gets nothing.
     */
    @Test
    void q04TheQuotaIsThePrincipalsWhateverTheBodySays() {
        UUID someoneElse = testData.createUser();
        String json = "{\"customerId\":\"" + someoneElse + "\",\"campaignId\":\"" + campaignId
                + "\",\"items\":[{\"productId\":\"" + productId + "\",\"quantity\":" + LIMIT + "}]}";

        assertThat(customer.post(PATH, json, "Idempotency-Key", "key-q04").statusCode()).isEqualTo(201);
        assertThat(quota(customerId)).isEqualTo(LIMIT);
        assertThat(quota(someoneElse)).isZero();

        String again = json.replace("\"quantity\":" + LIMIT, "\"quantity\":1");
        assertProblem(customer.post(PATH, again, "Idempotency-Key", "key-q04-again"), 409, "CUSTOMER_LIMIT_EXCEEDED");
        assertAllInvariants();
    }

    /**
     * Q-02 for T3: an expired reservation gives its quota back, once, and the customer can reserve again up to the
     * limit.
     */
    @Test
    void q02AnExpiredReservationGivesItsQuotaBack() {
        UUID reservationId = reservationId(reserve(customer, "key-expiring", LIMIT));
        assertProblem(reserve(customer, "key-refused", 1), 409, "CUSTOMER_LIMIT_EXCEEDED");
        jdbcClient.sql("UPDATE reservations SET expires_at = clock_timestamp() - interval '1 second' WHERE id = :id")
                .param("id", reservationId).update();

        assertThat(WorkerThread.call(workerTaskScheduler, expiryWorker::runOnce)).isEqualTo(1);
        assertThat(WorkerThread.call(workerTaskScheduler, expiryWorker::runOnce)).isZero();

        assertThat(quota(customerId)).isZero();
        assertThat(reserve(customer, "key-again", LIMIT).statusCode()).isEqualTo(201);
        assertThat(quota(customerId)).isEqualTo(LIMIT);
        assertAllInvariants();
        invariantAssertions.assertEveryExpiredReservationHasExactlyOneExpiredEvent();
    }

    /**
     * An offer without a limit keeps the customer's row all the same (CAM-003 decision, DatabaseDesign.md §3.13), so a
     * limit set later counts what the customer already holds. A limit lowered below the holdings takes nothing away:
     * the reservations stay, new ones are refused until the holdings are below the limit again.
     */
    @Test
    void aLimitSetOrLoweredLaterCountsTheExistingHoldings() {
        testData.setCustomerLimit(campaignId, productId, null);
        UUID first = reservationId(reserve(customer, "key-unlimited-1", 5));
        reservationId(reserve(customer, "key-unlimited-2", 5));
        assertThat(quota(customerId)).isEqualTo(10);
        assertAllInvariants();

        testData.setCustomerLimit(campaignId, productId, 6);
        assertProblem(reserve(customer, "key-limited", 1), 409, "CUSTOMER_LIMIT_EXCEEDED");
        assertThat(count("reservations")).isEqualTo(2);

        jdbcClient.sql("UPDATE reservations SET expires_at = clock_timestamp() - interval '1 second' WHERE id = :id")
                .param("id", first).update();
        assertThat(WorkerThread.call(workerTaskScheduler, expiryWorker::runOnce)).isEqualTo(1);
        assertThat(quota(customerId)).isEqualTo(5);
        assertThat(reserve(customer, "key-limited-again", 1).statusCode()).isEqualTo(201);
        assertProblem(reserve(customer, "key-limited-full", 1), 409, "CUSTOMER_LIMIT_EXCEEDED");
        assertThat(quota(customerId)).isEqualTo(6);
        assertAllInvariants();
    }

    /**
     * Q-01: one customer sends ten single-unit requests at once (distinct keys, plenty of stock). Exactly
     * {@value #LIMIT} succeed and the others are refused with {@code CUSTOMER_LIMIT_EXCEEDED}; the quota, the stock
     * and the reservations agree. Repeated, because the interleaving differs between runs.
     */
    @RepeatedTest(5)
    void q01ConcurrentRequestsOfOneCustomerNeverExceedTheLimit() throws Exception {
        int requests = 10;

        List<HttpResponse<String>> responses = runTogether(requests,
                index -> () -> reserve(customer, "key-concurrent-" + index, 1));

        assertThat(responses).filteredOn(response -> response.statusCode() == 201).hasSize(LIMIT);
        assertThat(responses).filteredOn(response -> response.statusCode() != 201).hasSize(requests - LIMIT)
                .allSatisfy(response -> assertProblem(response, 409, "CUSTOMER_LIMIT_EXCEEDED"));
        assertThat(quota(customerId)).isEqualTo(LIMIT);
        assertThat(count("reservations")).isEqualTo(LIMIT);
        assertThat(count("idempotency_records")).isEqualTo(LIMIT);
        assertThat(invariantAssertions.stockOf(productId).reserved()).isEqualTo(LIMIT);
        assertAllInvariants();
        invariantAssertions.assertEveryReservationHasExactlyOneCreatedEvent();
    }

    /**
     * Q-01 with mixed quantities: whatever the interleaving, the successful total stays within the limit, every
     * refusal is {@code CUSTOMER_LIMIT_EXCEEDED}, and no request that would still have fit was refused once the
     * holdings settled (the remainder is smaller than the smallest refused quantity).
     */
    @RepeatedTest(5)
    void q01ConcurrentRequestsOfMixedQuantitiesStayWithinTheLimit() throws Exception {
        int[] quantities = {1, 2, 3, 1, 2, 3, 1, 2};

        List<HttpResponse<String>> responses = runTogether(quantities.length,
                index -> () -> reserve(customer, "key-mixed-" + index, quantities[index]));

        int succeeded = 0;
        int smallestRefused = Integer.MAX_VALUE;
        for (int i = 0; i < quantities.length; i++) {
            if (responses.get(i).statusCode() == 201) {
                succeeded += quantities[i];
            } else {
                assertProblem(responses.get(i), 409, "CUSTOMER_LIMIT_EXCEEDED");
                smallestRefused = Math.min(smallestRefused, quantities[i]);
            }
        }
        assertThat(succeeded).isBetween(1, LIMIT);
        assertThat(LIMIT - succeeded).isLessThan(smallestRefused);
        assertThat(quota(customerId)).isEqualTo(succeeded);
        assertThat(invariantAssertions.stockOf(productId).reserved()).isEqualTo(succeeded);
        assertAllInvariants();
    }

    /**
     * Q-01, deterministic: request A takes the whole limit in the quota row and then waits for the inventory row,
     * which the test holds; request B of the same customer waits for A's quota row. When A commits, B's upsert
     * evaluates its limit condition against A's committed holdings and is refused — "count, then insert" would have
     * let B through.
     */
    @Test
    void q01ARequestWaitingForTheQuotaRowSeesTheCommittedHoldings() throws Exception {
        CompletableFuture<HttpResponse<String>> first;
        CompletableFuture<HttpResponse<String>> second;
        try (Connection inventoryHolder = dataSource.getConnection()) {
            inventoryHolder.setAutoCommit(false);
            execute(inventoryHolder, "SELECT 1 FROM inventory WHERE product_id = ? FOR UPDATE", productId);

            first = CompletableFuture.supplyAsync(() -> reserve(customer, "key-a", LIMIT));
            awaitSessionsWaitingForALock(1);
            second = CompletableFuture.supplyAsync(() -> reserve(customer, "key-b", 1));
            awaitSessionsWaitingForALock(2);

            inventoryHolder.rollback();
        }

        HttpResponse<String> a = first.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        HttpResponse<String> b = second.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertThat(a.statusCode()).as(a.body()).isEqualTo(201);
        assertProblem(b, 409, "CUSTOMER_LIMIT_EXCEEDED");
        assertThat(quota(customerId)).isEqualTo(LIMIT);
        assertThat(count("reservations")).isEqualTo(1);
        assertAllInvariants();
    }

    /**
     * The other outcome of the same race: A fails for stock after its quota upsert and rolls back, so B, which waited
     * for A's quota row, finds the holdings A never committed and is accepted.
     */
    @Test
    void q01ARequestWaitingForTheQuotaRowGoesAheadWhenTheHolderRollsBack() throws Exception {
        CompletableFuture<HttpResponse<String>> first;
        CompletableFuture<HttpResponse<String>> second;
        try (Connection inventoryHolder = dataSource.getConnection()) {
            inventoryHolder.setAutoCommit(false);
            execute(inventoryHolder, "SELECT 1 FROM inventory WHERE product_id = ? FOR UPDATE", productId);

            first = CompletableFuture.supplyAsync(() -> reserve(customer, "key-a", LIMIT));
            awaitSessionsWaitingForALock(1);
            second = CompletableFuture.supplyAsync(() -> reserve(customer, "key-b", 1));
            awaitSessionsWaitingForALock(2);

            execute(inventoryHolder, "UPDATE inventory SET on_hand_quantity = 2 WHERE product_id = ?", productId);
            inventoryHolder.commit();
        }

        HttpResponse<String> a = first.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        HttpResponse<String> b = second.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertProblem(a, 409, "INSUFFICIENT_STOCK");
        assertThat(b.statusCode()).as(b.body()).isEqualTo(201);
        assertThat(quota(customerId)).isEqualTo(1);
        assertThat(count("reservations")).isEqualTo(1);
        assertAllInvariants();
    }

    private ApiClient login(String email) {
        ApiClient client = new ApiClient(port).login(email, PASSWORD);
        clients.add(client);
        return client;
    }

    private HttpResponse<String> reserve(ApiClient client, String key, int quantity) {
        return reserve(client, key, campaignId, productId, quantity);
    }

    private static HttpResponse<String> reserve(ApiClient client, String key, UUID campaign, UUID product,
            int quantity) {
        return client.post(PATH, "{\"campaignId\":\"" + campaign + "\",\"items\":[{\"productId\":\"" + product
                + "\",\"quantity\":" + quantity + "}]}", "Idempotency-Key", key);
    }

    private long quota(UUID customer) {
        return invariantAssertions.quotaHeld(campaignId, productId, customer);
    }

    /** Invariants 1–6 of Architecture.md §6.0 (6 is the quota) and the stock bounds. */
    private void assertAllInvariants() {
        invariantAssertions.assertAllStateInvariants();
    }

    private static UUID reservationId(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return UUID.fromString(JSON.readTree(response.body()).get("reservationId").asString());
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.body()).contains("\"code\":\"" + code + "\"");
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

    /** The HTTP pool's lock_timeout is 2 s, so the holder must finish soon after the requests start waiting. */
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
}
