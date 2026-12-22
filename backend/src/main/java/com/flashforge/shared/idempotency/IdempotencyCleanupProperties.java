package com.flashforge.shared.idempotency;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code flashforge.idempotency.cleanup.*}: the cleanup worker of expired idempotency records (OPS-006,
 * {@code Architecture.md} §9.5). Checked when the properties are bound.
 *
 * @param enabled whether the worker runs on its schedule; the test profile turns it off and tests run rounds
 *     themselves
 * @param interval the pause between two runs; positive, default 5 minutes
 * @param batchSize the most records one delete statement removes; at least 1, default 1000
 */
@ConfigurationProperties("flashforge.idempotency.cleanup")
public record IdempotencyCleanupProperties(@DefaultValue("true") boolean enabled,
        @DefaultValue("5m") Duration interval, @DefaultValue("1000") int batchSize) {

    public IdempotencyCleanupProperties {
        if (interval == null || interval.isNegative() || interval.isZero()) {
            throw new IllegalArgumentException(
                    "flashforge.idempotency.cleanup.interval must be positive, was " + interval);
        }
        if (batchSize < 1) {
            throw new IllegalArgumentException(
                    "flashforge.idempotency.cleanup.batch-size must be at least 1, was " + batchSize);
        }
    }
}
