package com.flashforge.shared.metrics;

/**
 * A module's gauges whose values are read from the database ({@code Architecture.md} §13). Each bean keeps its
 * values in {@link CachedGauge}s; {@link GaugeRefreshWorker} calls {@link #refresh()} on the worker scheduler, so
 * the queries run on the worker connection pool and never on an HTTP request thread.
 */
public interface DatabaseGauges {

    /**
     * Reads the current values and sets the gauges. Must be cheap (an indexed aggregate) and must not lock.
     *
     * @throws RuntimeException if the values could not be read; the gauges then keep their previous values
     */
    void refresh();
}
