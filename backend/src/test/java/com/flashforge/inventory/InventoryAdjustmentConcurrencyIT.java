package com.flashforge.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.flashforge.support.ApiClient;
import com.flashforge.support.InvariantAssertions.StockSnapshot;
import com.flashforge.support.PostgresIntegrationTest;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * INV-003 under concurrency, against real PostgreSQL ({@code TestingStrategy.md} §3.1): Admin adjustments racing
 * customer reservations on one inventory row never bring {@code on_hand} below {@code reserved}, each successful
 * adjustment is applied exactly once with its audit entry and event, and a refused one leaves nothing behind.
 *
 * <p>The deterministic tests hold the inventory row on a second connection with an uncommitted reservation, confirm
 * in {@code pg_stat_activity} that the adjustment waits for it, and then end the holder: the adjustment's conditional
 * UPDATE decides on the row as committed after the wait (EvalPlanQual), not on the row it saw before.
 */
class InventoryAdjustmentConcurrencyIT extends PostgresIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String ADMIN_PASSWORD = "admin-test-password";
    private static final String CUSTOMER_PASSWORD = "customer-test-password";
    private static final BigDecimal SALE_PRICE = new BigDecimal("99.90");
    private static final long TIMEOUT_SECONDS = 60;
    private static final long INITIAL_STOCK = 10;
    private static final int CUSTOMERS = 12;
    /** Net -7 if all succeed; with the reservations, some of them must be refused. */
    private static final int[] DELTAS = {-3, -3, -3, 2, -2, 1, -4, 5};

    @LocalServerPort
    private int port;

    @Autowired
    private DataSource dataSource;

    private ApiClient admin;
    private UUID productId;
    private UUID campaignId;

    @BeforeEach
    void setUp() {
        testData.createUser("admin@example.test", "ADMIN", ADMIN_PASSWORD);
        admin = new ApiClient(port).login("admin@example.test", ADMIN_PASSWORD);
        productId = testData.createProductWithStock(INITIAL_STOCK);
        campaignId = testData.createActiveCampaign(productId, SALE_PRICE);
    }

    @AfterEach
    void closeClient() {
        admin.close();
    }

    /**
     * {@value #CUSTOMERS} one-unit reservations and {@code DELTAS.length} adjustments start together. Every response
     * is a success or the expected business refusal; the final stock is the initial stock plus the successful deltas,
     * the reserved quantity is the successful reservations, every adjustment response shows {@code onHand >=
     * reserved}, and audit entries, events and idempotency records match the successful adjustments one to one.
     */
    @RepeatedTest(5)
    void adjustmentsRacingReservationsNeverBringOnHandBelowReserved() throws Exception {
        List<String> emails = testData.createCustomers("racer-" + UUID.randomUUID(), CUSTOMERS, CUSTOMER_PASSWORD);
        List<ApiClient> customers = new ArrayList<>();
        try {
            for (String email : emails) {
                customers.add(new ApiClient(port).login(email, CUSTOMER_PASSWORD));
            }
            int total = CUSTOMERS + DELTAS.length;
            List<HttpResponse<String>> responses = runTogether(total, i -> i < CUSTOMERS
                    ? () -> reserve(customers.get(i), "reservation-" + i)
                    : () -> adjust("adjustment-" + i, DELTAS[i - CUSTOMERS]));

            long reserved = 0;
            long netDelta = 0;
            int adjusted = 0;
            for (int i = 0; i < total; i++) {
                HttpResponse<String> response = responses.get(i);
                if (i < CUSTOMERS) {
                    assertThat(response.statusCode()).as(response.body()).isIn(201, 409);
                    if (response.statusCode() == 201) {
                        reserved++;
                    } else {
                        assertThat(response.body()).contains("\"code\":\"INSUFFICIENT_STOCK\"");
                    }
                } else {
                    assertThat(response.statusCode()).as(response.body()).isIn(200, 409);
                    if (response.statusCode() == 200) {
                        JsonNode body = JSON.readTree(response.body());
                        assertThat(body.get("onHand").asLong()).isGreaterThanOrEqualTo(body.get("reserved").asLong());
                        netDelta += DELTAS[i - CUSTOMERS];
                        adjusted++;
                    } else {
                        assertThat(response.body()).contains("\"code\":\"INVENTORY_ADJUSTMENT_CONFLICT\"");
                    }
                }
            }

            StockSnapshot stock = invariantAssertions.stockOf(productId);
            assertThat(stock).isEqualTo(new StockSnapshot(INITIAL_STOCK + netDelta, reserved));
            assertThat(stock.onHand()).isGreaterThanOrEqualTo(stock.reserved());
            assertThat(count("audit_logs WHERE action = 'INVENTORY_ADJUSTED'")).isEqualTo(adjusted);
            assertThat(count("outbox_events WHERE event_type = 'InventoryAdjusted'")).isEqualTo(adjusted);
            assertThat(count("idempotency_records WHERE scope = 'ADJUST_INVENTORY'")).isEqualTo(adjusted);
            invariantAssertions.assertAllStateInvariants();
        } finally {
            customers.forEach(ApiClient::close);
        }
    }

    /**
     * A reservation of 4 holds the row, uncommitted. The adjustment of -8 is valid on the committed row it would see
     * first (10 on hand, 0 reserved) but not after the reservation commits (2 < 4): it waits, then is refused with
     * {@code 409 INVENTORY_ADJUSTMENT_CONFLICT} and writes nothing.
     */
    @Test
    void anAdjustmentWaitingForAReservationDecidesOnTheCommittedReservation() throws Exception {
        CompletableFuture<HttpResponse<String>> request;
        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            UUID customerId = reserveUncommitted(holder, 4);

            request = CompletableFuture.supplyAsync(() -> adjust("key-1", -8));
            awaitAdjustmentWaitingForTheRow();
            holder.commit();
            testData.holdQuota(campaignId, productId, customerId, 4);
        }

        HttpResponse<String> response = request.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(409);
        assertThat(response.body()).contains("\"code\":\"INVENTORY_ADJUSTMENT_CONFLICT\"");
        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(10, 4));
        assertThat(count("audit_logs")).isZero();
        assertThat(count("outbox_events WHERE event_type = 'InventoryAdjusted'")).isZero();
        assertThat(count("idempotency_records")).isZero();
        invariantAssertions.assertAllStateInvariants();
    }

    /** The control case: the holder rolls back, so the waiting adjustment of -8 succeeds on 10 on hand. */
    @Test
    void anAdjustmentWaitingForARolledBackReservationSucceeds() throws Exception {
        CompletableFuture<HttpResponse<String>> request;
        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            reserveUncommitted(holder, 4);

            request = CompletableFuture.supplyAsync(() -> adjust("key-1", -8));
            awaitAdjustmentWaitingForTheRow();
            holder.rollback();
        }

        HttpResponse<String> response = request.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(2, 0));
        assertThat(count("audit_logs WHERE action = 'INVENTORY_ADJUSTED'")).isEqualTo(1);
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * What T1 writes, on the holder connection and uncommitted: an {@code ACTIVE} reservation with its item and
     * {@code ReservationCreated} event, and the conditional stock UPDATE last, so that the row lock is held from then
     * on. The quota row (CAM-003) is added by the caller after a commit.
     *
     * @return the reservation's customer
     */
    private UUID reserveUncommitted(Connection holder, int quantity) throws Exception {
        UUID customerId = testData.createUser();
        UUID reservationId = UUID.randomUUID();
        execute(holder, """
                INSERT INTO reservations (id, customer_id, campaign_id, status, expires_at)
                VALUES (?, ?, ?, 'ACTIVE', clock_timestamp() + interval '10 minutes')
                """, reservationId, customerId, campaignId);
        execute(holder, """
                INSERT INTO reservation_items (id, reservation_id, product_id, quantity, unit_price, currency)
                VALUES (gen_random_uuid(), ?, ?, ?, ?, 'TRY')
                """, reservationId, productId, quantity, SALE_PRICE);
        execute(holder, """
                INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, schema_version, payload, status,
                                           attempt_count, processed_at)
                VALUES (gen_random_uuid(), 'RESERVATION', ?, 'ReservationCreated', 1, '{}'::jsonb, 'PROCESSED', 1,
                        clock_timestamp())
                """, reservationId);
        execute(holder, """
                UPDATE inventory SET reserved_quantity = reserved_quantity + ?
                 WHERE product_id = ? AND on_hand_quantity - reserved_quantity >= ?
                """, quantity, productId, quantity);
        return customerId;
    }

    /** The HTTP pool's lock_timeout is 2 s, so the holder must end soon after the adjustment starts waiting. */
    private void awaitAdjustmentWaitingForTheRow() {
        await().atMost(Duration.ofSeconds(1)).pollInterval(Duration.ofMillis(5))
                .until(() -> jdbcClient.sql("""
                                SELECT count(*) FROM pg_stat_activity
                                 WHERE datname = current_database() AND wait_event_type = 'Lock'
                                   AND query LIKE '%UPDATE inventory%on_hand_quantity + %'
                                """).query(Long.class).single() == 1);
    }

    private HttpResponse<String> reserve(ApiClient customer, String key) {
        return customer.post("/api/v1/reservations", "{\"campaignId\":\"" + campaignId + "\",\"items\":[{\"productId\":\""
                + productId + "\",\"quantity\":1}]}", "Idempotency-Key", key);
    }

    private HttpResponse<String> adjust(String key, int delta) {
        return admin.post("/api/v1/admin/inventory/" + productId + "/adjustments",
                "{\"delta\":" + delta + ",\"reason\":\"Concurrent adjustment\"}", "Idempotency-Key", key);
    }

    /** Starts every request on its own virtual thread behind one gate and returns the responses in order. */
    private static List<HttpResponse<String>> runTogether(int count,
            java.util.function.IntFunction<Supplier<HttpResponse<String>>> request) throws Exception {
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

    private static void execute(Connection connection, String sql, Object... parameters) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                statement.setObject(i + 1, parameters[i]);
            }
            statement.execute();
        }
    }

    private long count(String tableAndCondition) {
        return jdbcClient.sql("SELECT count(*) FROM " + tableAndCondition).query(Long.class).single();
    }
}
