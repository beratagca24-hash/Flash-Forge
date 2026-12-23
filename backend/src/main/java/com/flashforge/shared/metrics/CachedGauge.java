package com.flashforge.shared.metrics;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * A gauge whose value is set by code and only read by the registry: reading it (an {@code /actuator/metrics}
 * request, OPS-002) never runs a query. Gauges whose value comes from the database are refreshed by
 * {@link GaugeRefreshWorker} on the worker scheduler ({@code Architecture.md} §13). The value is {@code 0} until
 * the first refresh and keeps its last value when a refresh fails.
 */
public final class CachedGauge {

    private final AtomicReference<Double> value = new AtomicReference<>(0.0);

    private CachedGauge() {
    }

    /**
     * Registers a new gauge. Call once per name; Micrometer keeps the first gauge registered under a name.
     *
     * @param baseUnit e.g. {@code "seconds"}; {@code null} for a plain count
     */
    public static CachedGauge register(MeterRegistry registry, String name, String description, String baseUnit) {
        Objects.requireNonNull(registry, "registry");
        CachedGauge gauge = new CachedGauge();
        Gauge.builder(name, gauge.value, AtomicReference::get)
                .description(description)
                .baseUnit(baseUnit)
                .strongReference(true)
                .register(registry);
        return gauge;
    }

    public void set(double newValue) {
        value.set(newValue);
    }

    public double value() {
        return value.get();
    }
}
