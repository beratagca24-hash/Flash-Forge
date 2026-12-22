package com.flashforge.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Future;

import org.junit.jupiter.api.RepeatedTest;

import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.payment.application.PaymentReconciler;
import com.flashforge.paymentsimulator.ChaosPaymentGateway.Fault;
import com.flashforge.paymentsimulator.PaymentSimulator.Scenario;
import com.flashforge.support.InvariantAssertions.StockSnapshot;
import com.flashforge.support.WorkerThread;

/**
 * PAY-003 / PAY-004 under concurrency against a real PostgreSQL. Repeated, because a race shows up only sometimes.
 *
 * <ul>
 *   <li>R-09: four reconcilers (separate instances, as on four nodes) start together over 40 due {@code UNKNOWN}
 *       attempts whose provider states are mixed. Every attempt is claimed exactly once (one {@code query} each),
 *       only the attempts without a provider record are authorized again, nothing is voided, no lease is lost, and
 *       stock, order and simulator agree.</li>
 *   <li>All recovery paths at once: dispatcher, reconcilers and the T6' worker run together over fresh orders,
 *       {@code UNKNOWN} attempts before and after their deadline, and stale {@code PENDING} attempts whose
 *       {@code OrderCreated} is redelivered at the same time. After a sequential drain every attempt has the one
 *       final state its provider decision allows, whatever the interleaving was; one provider record each, one
 *       outcome event per terminal attempt, every event processed, invariants 1–5.</li>
 * </ul>
 */
class ReconciliationConcurrencyIT extends ReconciliationTestSupport {

    /** The worker scheduler has four threads (ADR-010 §4); every loop below runs on one of them. */
    private static final int LOOPS = 4;
    private static final long STOCK_PER_GROUP = 50;

    private enum ProviderState {
        SUCCEED, FAIL, HOLD, NONE, VOIDED
    }

    @RepeatedTest(5)
    void r09ConcurrentReconcilersClaimEveryUnknownAttemptExactlyOnce() {
        UUID productId = testData.createProductWithStock(STOCK_PER_GROUP);
        UUID campaignId = testData.createActiveCampaign(productId, UNIT_PRICE);
        Map<PendingOrder, ProviderState> orders = new LinkedHashMap<>();
        for (int i = 0; i < 40; i++) {
            PendingOrder order = pendingOrder(productId, campaignId, 1, null);
            makeUnknown(order, false);
            ProviderState state = ProviderState.values()[i % ProviderState.values().length];
            prepareProvider(order, state, Scenario.SUCCEED);
            orders.put(order, state);
        }
        SpyGateway spy = new SpyGateway(gateway);
        double leaseLostBefore = reconciliationLeaseLostCount();

        List<Callable<Integer>> loops = new ArrayList<>();
        for (int i = 0; i < LOOPS; i++) {
            PaymentReconciler reconciler = reconcilerWith(spy);
            loops.add(() -> untilIdle(reconciler::runOnce));
        }
        int reconciled = runTogether(loops);

        long notFound = orders.values().stream().filter(state -> state == ProviderState.NONE).count();
        assertThat(reconciled).isEqualTo(orders.size());
        assertThat(spy.queries()).isEqualTo(orders.size());
        assertThat(spy.authorizes()).isEqualTo((int) notFound);
        assertThat(spy.voids()).isZero();
        assertThat(reconciliationLeaseLostCount()).isEqualTo(leaseLostBefore);
        long sold = 0;
        long held = 0;
        for (Map.Entry<PendingOrder, ProviderState> entry : orders.entrySet()) {
            PendingOrder order = entry.getKey();
            String expected = beforeDeadline(entry.getValue(), Scenario.SUCCEED);
            Map<String, Object> row = reconcileRow(order.attemptId());
            assertThat(row).as("%s attempt", entry.getValue()).containsEntry("status", expected)
                    .containsEntry("locked_by", null).containsEntry("authorize_request_count",
                            entry.getValue() == ProviderState.NONE ? 2 : 1);
            if (expected.equals("UNKNOWN")) {
                assertThat(row).containsEntry("reconcile_attempts", 1);
            } else {
                assertThat(paymentEvents(order.attemptId(), outcomeEvent(expected))).isEqualTo(1);
            }
            sold += expected.equals("SUCCEEDED") ? 1 : 0;
            held += expected.equals("UNKNOWN") ? 1 : 0;
        }
        assertThat(simulatedPayments()).isEqualTo(orders.size());
        assertThat(stock(productId)).isEqualTo(new StockSnapshot(STOCK_PER_GROUP - sold, held));
        invariantAssertions.assertAllStateInvariants();
    }

    @RepeatedTest(5)
    void dispatcherReconcilersAndStaleRecoveryTogetherReachOneFinalStatePerAttempt() throws Exception {
        Map<UUID, String> expected = new HashMap<>();
        Map<UUID, UUID> productOf = new HashMap<>();
        List<PendingOrder> stale = new ArrayList<>();

        // C: stale PENDING. The first dispatch was recorded but the request never reached the provider; the
        // dispatch is six minutes old (T6' due) and the OrderCreated retry is due now (a redelivery races T6').
        UUID productC = testData.createProductWithStock(STOCK_PER_GROUP);
        UUID campaignC = testData.createActiveCampaign(productC, UNIT_PRICE);
        for (int i = 0; i < 6; i++) {
            PendingOrder order = pendingOrder(productC, campaignC, 1, null);
            Scenario scenario = i % 2 == 0 ? Scenario.SUCCEED : Scenario.FAIL;
            simulator.overrideScenario(order.attemptId(), scenario, null);
            expected.put(order.attemptId(), scenario == Scenario.SUCCEED ? "SUCCEEDED" : "FAILED");
            productOf.put(order.attemptId(), productC);
            stale.add(order);
        }
        chaos.inject(Fault.DROP_REQUEST);
        assertThat(runRound(applicationDispatcher)).isEqualTo(stale.size());
        chaos.clear();
        for (PendingOrder order : stale) {
            assertThat(eventStatus(order.eventId())).isEqualTo("RETRY_SCHEDULED");
            dispatchedMinutesAgo(order.attemptId(), 6);
            makeEventDue(order.eventId());
        }

        // B: UNKNOWN before the deadline; D: UNKNOWN after it. Every provider state; NONE decides by FAIL on a
        // repeated authorize (B) or becomes a void tombstone (D).
        UUID productB = testData.createProductWithStock(STOCK_PER_GROUP);
        UUID campaignB = testData.createActiveCampaign(productB, UNIT_PRICE);
        UUID productD = testData.createProductWithStock(STOCK_PER_GROUP);
        UUID campaignD = testData.createActiveCampaign(productD, UNIT_PRICE);
        for (int i = 0; i < 10; i++) {
            ProviderState state = ProviderState.values()[i % ProviderState.values().length];
            PendingOrder before = pendingOrder(productB, campaignB, 1, null);
            makeUnknown(before, false);
            prepareProvider(before, state, Scenario.FAIL);
            expected.put(before.attemptId(), beforeDeadline(state, Scenario.FAIL));
            productOf.put(before.attemptId(), productB);
            if (state != ProviderState.VOIDED) {
                PendingOrder after = pendingOrder(productD, campaignD, 1, null);
                makeUnknown(after, true);
                prepareProvider(after, state, Scenario.FAIL);
                expected.put(after.attemptId(), afterDeadline(state));
                productOf.put(after.attemptId(), productD);
            }
        }

        // A: fresh orders, paid by the dispatcher; HOLD ends UNKNOWN (first check 24-36 s later, after this test).
        UUID productA = testData.createProductWithStock(STOCK_PER_GROUP);
        UUID campaignA = testData.createActiveCampaign(productA, UNIT_PRICE);
        for (int i = 0; i < 9; i++) {
            PendingOrder order = pendingOrder(productA, campaignA, 1, null);
            Scenario scenario = Scenario.values()[i % Scenario.values().length];
            simulator.overrideScenario(order.attemptId(), scenario, null);
            expected.put(order.attemptId(), switch (scenario) {
                case SUCCEED -> "SUCCEEDED";
                case FAIL -> "FAILED";
                case HOLD -> "UNKNOWN";
            });
            productOf.put(order.attemptId(), productA);
        }
        double leaseLostBefore = reconciliationLeaseLostCount();
        PaymentReconciler secondReconciler = reconcilerWith(gateway);

        runTogether(List.of(
                () -> untilIdle(applicationDispatcher::runOnce),
                () -> untilIdle(applicationReconciler::runOnce),
                () -> untilIdle(secondReconciler::runOnce),
                () -> untilIdle(() -> stalePendingRecovery.runOnce() + applicationDispatcher.runOnce())));
        for (int pass = 0; pass < 10; pass++) {
            int work = untilIdle(() -> runRound(applicationDispatcher)) + runStalePendingRecovery()
                    + untilIdle(() -> runReconciliation(applicationReconciler));
            if (work == 0) {
                break;
            }
        }

        assertThat(reconciliationLeaseLostCount()).isEqualTo(leaseLostBefore);
        Map<UUID, long[]> stockOf = new HashMap<>();
        for (Map.Entry<UUID, String> entry : expected.entrySet()) {
            UUID attemptId = entry.getKey();
            String status = entry.getValue();
            Map<String, Object> row = reconcileRow(attemptId);
            assertThat(row).as("attempt of product %s", productOf.get(attemptId)).containsEntry("status", status)
                    .containsEntry("locked_by", null);
            if (!status.equals("UNKNOWN")) {
                assertThat(paymentEvents(attemptId, outcomeEvent(status))).as("outcome event").isEqualTo(1);
            }
            if (productOf.get(attemptId).equals(productC)) {
                // Redelivery and repeated authorize may both have sent one: same ID, same decision.
                assertThat(((Number) row.get("authorize_request_count")).intValue()).isBetween(2, 3);
                assertThat(paymentEvents(attemptId, OutboxEventType.PAYMENT_OUTCOME_UNKNOWN)).isLessThanOrEqualTo(1);
            }
            assertThat(simulatedPayment(attemptId)).containsEntry("status", providerStatus(status));
            long[] counts = stockOf.computeIfAbsent(productOf.get(attemptId), id -> new long[2]);
            counts[0] += status.equals("SUCCEEDED") ? 1 : 0;
            counts[1] += status.equals("UNKNOWN") ? 1 : 0;
        }
        assertThat(simulatedPayments()).isEqualTo(expected.size());
        stockOf.forEach((productId, counts) -> assertThat(stock(productId)).as("stock of %s", productId)
                .isEqualTo(new StockSnapshot(STOCK_PER_GROUP - counts[0], counts[1])));
        assertThat(jdbcClient.sql("SELECT count(*) FROM outbox_events WHERE status <> 'PROCESSED'")
                .query(Long.class).single()).isZero();
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * Gives the provider the state for an {@code UNKNOWN} attempt; {@code NONE} leaves no record and decides by
     * {@code repeated} when the attempt is authorized again.
     */
    private void prepareProvider(PendingOrder order, ProviderState state, Scenario repeated) {
        switch (state) {
            case SUCCEED -> providerDecides(order, Scenario.SUCCEED);
            case FAIL -> providerDecides(order, Scenario.FAIL);
            case HOLD -> providerDecides(order, Scenario.HOLD);
            case NONE -> simulator.overrideScenario(order.attemptId(), repeated, null);
            case VOIDED -> providerVoided(order);
        }
    }

    private static String beforeDeadline(ProviderState state, Scenario repeated) {
        return switch (state) {
            case SUCCEED -> "SUCCEEDED";
            case FAIL -> "FAILED";
            case HOLD -> "UNKNOWN";
            case NONE -> repeated == Scenario.SUCCEED ? "SUCCEEDED" : "FAILED";
            case VOIDED -> "VOIDED";
        };
    }

    private static String afterDeadline(ProviderState state) {
        return switch (state) {
            case SUCCEED -> "SUCCEEDED";
            case FAIL -> "FAILED";
            case HOLD, NONE, VOIDED -> "VOIDED";
        };
    }

    private static String providerStatus(String attemptStatus) {
        return attemptStatus.equals("UNKNOWN") ? "PENDING" : attemptStatus;
    }

    private static OutboxEventType outcomeEvent(String attemptStatus) {
        return switch (attemptStatus) {
            case "SUCCEEDED" -> OutboxEventType.PAYMENT_SUCCEEDED;
            case "FAILED" -> OutboxEventType.PAYMENT_FAILED;
            case "VOIDED" -> OutboxEventType.PAYMENT_VOIDED;
            default -> throw new IllegalArgumentException(attemptStatus);
        };
    }

    /** Runs a round again and again until one does nothing; returns the work of all rounds. */
    private static int untilIdle(Callable<Integer> round) throws Exception {
        int total = 0;
        for (int done = round.call(); done > 0; done = round.call()) {
            total += done;
        }
        return total;
    }

    /** Starts the loops together on the worker scheduler and returns the sum of their results. */
    private int runTogether(List<Callable<Integer>> loops) {
        CyclicBarrier start = new CyclicBarrier(loops.size());
        List<Future<Integer>> running = new ArrayList<>();
        for (Callable<Integer> loop : loops) {
            running.add(WorkerThread.submit(workerTaskScheduler, () -> {
                start.await();
                return loop.call();
            }));
        }
        int total = 0;
        for (Future<Integer> loop : running) {
            total += WorkerThread.await(loop, 120);
        }
        return total;
    }
}
