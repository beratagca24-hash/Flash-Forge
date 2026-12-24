/**
 * Observability shared by the modules (OPS-003, OPS-004, ADR-013): the Prometheus scrape listener on its own port
 * ({@link com.flashforge.shared.observability.MetricsScrapeConfiguration}), the observation and span rules that keep
 * traces meaningful and free of secrets ({@link com.flashforge.shared.observability.ObservabilityConfiguration}), and
 * the helper that runs a command inside a Micrometer {@code Observation} with an {@code outcome} from a fixed set
 * ({@link com.flashforge.shared.observability.Observations}). One observation is both a span (Micrometer Tracing,
 * OpenTelemetry bridge) and a timer ({@code <name>_seconds_count/sum/max}); only low-cardinality key values become
 * metric tags.
 */
package com.flashforge.shared.observability;
