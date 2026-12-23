package com.flashforge.shared.metrics;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Refreshes every {@link DatabaseGauges} bean (OPS-002, {@code Architecture.md} §13). A round calls each one in
 * turn; one that fails is logged and keeps its previous values, the others are still refreshed.
 *
 * <p>Call {@link #runOnce()} outside a transaction on a worker scheduler thread, so the queries use the worker
 * connection pool; the schedule is set up in {@link GaugeRefreshConfiguration}. A metrics request therefore only
 * reads values in memory and can neither wait for the database nor take a connection of the HTTP pool.
 */
public class GaugeRefreshWorker {

    private static final Logger log = LoggerFactory.getLogger(GaugeRefreshWorker.class);

    private final List<DatabaseGauges> gauges;

    public GaugeRefreshWorker(List<DatabaseGauges> gauges) {
        this.gauges = List.copyOf(gauges);
    }

    /**
     * One round. Must be called outside a transaction.
     *
     * @return how many {@link DatabaseGauges} beans were refreshed
     */
    public int runOnce() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("The gauge refresh must run outside a transaction");
        }
        int refreshed = 0;
        for (DatabaseGauges gauge : gauges) {
            try {
                gauge.refresh();
                refreshed++;
            } catch (RuntimeException failure) {
                log.warn("Gauges of {} could not be refreshed; they keep their previous values",
                        gauge.getClass().getSimpleName(), failure);
            }
        }
        return refreshed;
    }
}
