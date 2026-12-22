package com.flashforge.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Future;

import org.junit.jupiter.api.RepeatedTest;

import com.flashforge.paymentsimulator.PaymentSimulator.Scenario;
import com.flashforge.support.InvariantAssertions.StockSnapshot;
import com.flashforge.support.WorkerThread;

/**
 * PAY-002 under concurrent dispatch against a real PostgreSQL: three dispatcher loops (the application's dispatcher,
 * as the schedule runs it with several threads, §9.5) start together on the worker scheduler and pay 45 orders of
 * three products with mixed scenarios (succeed, decline, hold). Every attempt gets exactly one dispatch, one
 * {@code authorize} and one outcome; the stock of each product is sold exactly for the succeeded orders, released
 * for the declined ones and still reserved for the held ones; invariants 1–5, the outcome events and the agreement
 * with the simulator hold. Repeated, because a race shows up only sometimes.
 */
class PaymentConcurrencyIT extends PaymentTestSupport {

    private static final int PRODUCTS = 3;
    private static final int ORDERS_PER_PRODUCT = 15;
    private static final int DISPATCHERS = 3;
    private static final long STOCK_PER_PRODUCT = 20;

    @RepeatedTest(5)
    void concurrentDispatchersPayEveryOrderExactlyOnce() throws Exception {
        List<UUID> products = new ArrayList<>();
        List<PendingOrder> orders = new ArrayList<>();
        for (int p = 0; p < PRODUCTS; p++) {
            UUID productId = testData.createProductWithStock(STOCK_PER_PRODUCT);
            UUID campaignId = testData.createActiveCampaign(productId, UNIT_PRICE);
            products.add(productId);
            for (int i = 0; i < ORDERS_PER_PRODUCT; i++) {
                PendingOrder order = pendingOrder(productId, campaignId, 1, null);
                simulator.overrideScenario(order.attemptId(), scenarioOf(orders.size()), null);
                orders.add(order);
            }
        }
        CyclicBarrier start = new CyclicBarrier(DISPATCHERS);
        List<Future<Integer>> loops = new ArrayList<>();
        for (int d = 0; d < DISPATCHERS; d++) {
            loops.add(WorkerThread.submit(workerTaskScheduler, () -> {
                start.await();
                int claimed = 0;
                for (int round = applicationDispatcher.runOnce(); round > 0; round = applicationDispatcher.runOnce()) {
                    claimed += round;
                }
                return claimed;
            }));
        }
        int claimed = 0;
        for (Future<Integer> loop : loops) {
            claimed += WorkerThread.await(loop, 120);
        }

        // 45 OrderCreated + one outcome event each; no event was claimed twice (no lease expired).
        assertThat(claimed).isEqualTo(2 * orders.size());
        for (int i = 0; i < orders.size(); i++) {
            PendingOrder order = orders.get(i);
            Map<String, Object> attempt = attempt(order.attemptId());
            assertThat(attempt).as("attempt %d", i).containsEntry("status", expectedStatus(scenarioOf(i)))
                    .containsEntry("authorize_request_count", 1);
            assertThat(simulatedPayment(order.attemptId())).as("simulator row %d", i)
                    .containsEntry("authorize_calls", 1);
            assertThat(event(order.eventId())).containsEntry("status", "PROCESSED").containsEntry("attempt_count", 1);
        }
        assertThat(simulatedPayments()).isEqualTo(orders.size());
        for (int p = 0; p < PRODUCTS; p++) {
            long sold = 0;
            long held = 0;
            for (int i = p * ORDERS_PER_PRODUCT; i < (p + 1) * ORDERS_PER_PRODUCT; i++) {
                sold += scenarioOf(i) == Scenario.SUCCEED ? 1 : 0;
                held += scenarioOf(i) == Scenario.HOLD ? 1 : 0;
            }
            assertThat(stock(products.get(p))).isEqualTo(new StockSnapshot(STOCK_PER_PRODUCT - sold, held));
        }
        assertThat(jdbcClient.sql("SELECT count(*) FROM outbox_events WHERE status <> 'PROCESSED'")
                .query(Long.class).single()).isZero();
        invariantAssertions.assertAllStateInvariants();
    }

    private static Scenario scenarioOf(int index) {
        return Scenario.values()[index % Scenario.values().length];
    }

    private static String expectedStatus(Scenario scenario) {
        return switch (scenario) {
            case SUCCEED -> "SUCCEEDED";
            case FAIL -> "FAILED";
            case HOLD -> "UNKNOWN";
        };
    }
}
