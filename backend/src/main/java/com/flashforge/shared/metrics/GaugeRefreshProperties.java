package com.flashforge.shared.metrics;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code flashforge.metrics.gauge-refresh.*}: the refresh of the database-backed gauges (OPS-002,
 * {@code Architecture.md} §13). Checked when the properties are bound.
 *
 * @param enabled whether the refresh runs on its schedule; the test profile turns it off and tests run rounds
 *     themselves
 * @param interval the pause between two refreshes; positive, default 15 seconds (a gauge is at most this much
 *     plus one query old)
 */
@ConfigurationProperties("flashforge.metrics.gauge-refresh")
public record GaugeRefreshProperties(@DefaultValue("true") boolean enabled, @DefaultValue("15s") Duration interval) {

    public GaugeRefreshProperties {
        if (interval == null || interval.isNegative() || interval.isZero()) {
            throw new IllegalArgumentException(
                    "flashforge.metrics.gauge-refresh.interval must be positive, was " + interval);
        }
    }
}
