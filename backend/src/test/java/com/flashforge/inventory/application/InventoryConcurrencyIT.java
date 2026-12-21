package com.flashforge.inventory.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.IntUnaryOperator;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.flashforge.inventory.domain.InsufficientStockException;
import com.flashforge.support.InvariantAssertions.StockSnapshot;
import com.flashforge.support.PostgresIntegrationTest;

/**
 * Overselling test for the atomic stock reservation (INV-002) against a real PostgreSQL.
 *
 * <p><b>Coordination.</b> Every request runs on its own virtual thread and parks on a start gate until
 * all requests are submitted and waiting; the gate then opens once, so all requests compete at the same
 * moment. No {@code Thread.sleep}, no timing assumptions: the outcome is checked against invariants that
 * must hold for <i>any</i> interleaving.
 *
 * <p><b>Contention level.</b> Database concurrency is bounded by the Hikari pool, which uses the
 * production HTTP pool size (20, ADR-011). 1,000 requests therefore queue on 20 connections and hit the
 * same inventory row with up to 20 concurrent transactions — the realistic hot-row situation.
 *
 * <p><b>Transactions.</b> The test class is not transactional; each {@code reserve} call commits or rolls
 * back in its own READ COMMITTED transaction, exactly as in production.
 */
class InventoryConcurrencyIT extends PostgresIntegrationTest {

    private static final int INITIAL_STOCK = 100;
    private static final int CONCURRENT_REQUESTS = 1_000;
    private static final long GATE_TIMEOUT_SECONDS = 30;
    private static final long RESULT_TIMEOUT_SECONDS = 60;

    @Autowired
    private InventoryService inventoryService;

    /**
     * Acceptance criterion of this phase: 100 units, 1,000 concurrent single-unit requests →
     * exactly 100 succeed, 900 are rejected as insufficient stock, and the database holds exactly
     * 100 reserved units. Repeated to show the result does not depend on a lucky interleaving.
     */
    @RepeatedTest(5)
    void thousandConcurrentSingleUnitReservationsNeverOversell() throws Exception {
        UUID productId = testData.createProductWithStock(INITIAL_STOCK);

        List<Outcome> outcomes = runConcurrently(productId, CONCURRENT_REQUESTS, request -> 1);

        long succeeded = outcomes.stream().filter(Outcome::succeeded).count();
        long rejected = outcomes.size() - succeeded;
        assertThat(succeeded).as("successful reservations").isEqualTo(INITIAL_STOCK);
        assertThat(rejected).as("rejected reservations").isEqualTo(CONCURRENT_REQUESTS - INITIAL_STOCK);

        StockSnapshot stock = invariantAssertions.stockOf(productId);
        assertThat(stock.onHand()).as("on hand quantity").isEqualTo(INITIAL_STOCK);
        assertThat(stock.reserved()).as("reserved quantity in the database").isEqualTo(INITIAL_STOCK);
        assertThat(stock.available()).as("available quantity").isZero();
        invariantAssertions.assertNoInventoryRowViolatesStockBounds();
    }

    /**
     * Mixed quantities (1–5, fixed seed) with demand far above stock. Beyond "no overselling", this checks
     * that the database reserved exactly what the successful requests asked for, and that no stock was
     * left behind that a rejected request could still have taken: available stock only decreases, so the
     * final available quantity must be smaller than every rejected request's quantity.
     */
    @Test
    void concurrentMixedQuantityReservationsReserveExactlyTheAcceptedDemand() throws Exception {
        UUID productId = testData.createProductWithStock(INITIAL_STOCK);
        int[] quantities = new Random(20261221L).ints(CONCURRENT_REQUESTS, 1, 6).toArray();

        List<Outcome> outcomes = runConcurrently(productId, CONCURRENT_REQUESTS, request -> quantities[request]);

        long acceptedQuantity = outcomes.stream().filter(Outcome::succeeded).mapToLong(Outcome::quantity).sum();
        int smallestRejectedQuantity = outcomes.stream()
                .filter(outcome -> !outcome.succeeded())
                .mapToInt(Outcome::quantity)
                .min()
                .orElseThrow(() -> new AssertionError("demand exceeds stock, so some requests must be rejected"));

        StockSnapshot stock = invariantAssertions.stockOf(productId);
        assertThat(stock.reserved()).as("reserved quantity equals accepted demand").isEqualTo(acceptedQuantity);
        assertThat(stock.reserved()).as("reserved quantity within stock").isLessThanOrEqualTo(INITIAL_STOCK);
        assertThat(stock.available()).as("no leftover stock a rejected request could have taken")
                .isLessThan(smallestRejectedQuantity);
        invariantAssertions.assertNoInventoryRowViolatesStockBounds();
    }

    /**
     * Submits {@code requestCount} reservations that all start at the same moment and waits for every
     * result. An unexpected exception in any request (anything other than insufficient stock) fails the
     * test with that exception as the cause.
     */
    private List<Outcome> runConcurrently(UUID productId, int requestCount, IntUnaryOperator quantityOfRequest)
            throws InterruptedException, ExecutionException, TimeoutException {
        CountDownLatch allWaiting = new CountDownLatch(requestCount);
        CountDownLatch startGate = new CountDownLatch(1);
        List<Future<Outcome>> futures = new ArrayList<>(requestCount);

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                for (int request = 0; request < requestCount; request++) {
                    int quantity = quantityOfRequest.applyAsInt(request);
                    futures.add(executor.submit(reservation(productId, quantity, allWaiting, startGate)));
                }
                assertThat(allWaiting.await(GATE_TIMEOUT_SECONDS, TimeUnit.SECONDS))
                        .as("all requests reached the start gate").isTrue();
            } finally {
                // Always open the gate: if submission failed, parked threads must still finish so that
                // closing the executor cannot hang.
                startGate.countDown();
            }

            List<Outcome> outcomes = new ArrayList<>(requestCount);
            for (Future<Outcome> future : futures) {
                outcomes.add(future.get(RESULT_TIMEOUT_SECONDS, TimeUnit.SECONDS));
            }
            return outcomes;
        }
    }

    private Callable<Outcome> reservation(UUID productId, int quantity, CountDownLatch allWaiting,
                                          CountDownLatch startGate) {
        return () -> {
            allWaiting.countDown();
            startGate.await();
            try {
                inventoryService.reserve(productId, quantity);
                return new Outcome(quantity, true);
            } catch (InsufficientStockException rejected) {
                return new Outcome(quantity, false);
            }
        };
    }

    private record Outcome(int quantity, boolean succeeded) {
    }
}
