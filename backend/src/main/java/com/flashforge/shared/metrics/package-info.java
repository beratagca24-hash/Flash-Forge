/**
 * Application metrics shared by the modules (OPS-002, {@code Architecture.md} §13): gauges set by code
 * ({@link com.flashforge.shared.metrics.CachedGauge}) and the worker that refreshes the database-backed ones on the
 * worker scheduler ({@link com.flashforge.shared.metrics.GaugeRefreshWorker}). Counters are registered by the
 * component that counts the event. Metrics are read through {@code /actuator/metrics}, which only an Admin session
 * may call.
 */
package com.flashforge.shared.metrics;
