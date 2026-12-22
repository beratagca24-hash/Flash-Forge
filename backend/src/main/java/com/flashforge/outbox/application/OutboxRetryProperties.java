package com.flashforge.outbox.application;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code flashforge.outbox.retry.*}: retry and backoff of failed outbox events (OUT-004, {@code Architecture.md}
 * §6.8, {@code ProjectTechnology.md}): 10 s × 2^(n−1), at most 5 minutes, ±20 % jitter, at most 10 attempts.
 * Checked when the properties are bound.
 *
 * @param maxAttempts attempts before {@code DEAD_LETTER}; at least 1, default 10
 * @param initialDelay the delay after the first failed attempt, before jitter; positive, default 10 seconds
 * @param maxDelay the cap of the delay before jitter; at least {@code initialDelay}, default 5 minutes
 * @param jitter the relative jitter: the delay is multiplied by a uniform factor in
 *     {@code [1 − jitter, 1 + jitter]}; from 0 (inclusive) to 1 (exclusive), default 0.2
 */
@ConfigurationProperties("flashforge.outbox.retry")
public record OutboxRetryProperties(@DefaultValue("10") int maxAttempts, @DefaultValue("10s") Duration initialDelay,
        @DefaultValue("5m") Duration maxDelay, @DefaultValue("0.2") double jitter) {

    public OutboxRetryProperties {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException(
                    "flashforge.outbox.retry.max-attempts must be at least 1, was " + maxAttempts);
        }
        if (initialDelay == null || initialDelay.isNegative() || initialDelay.isZero()) {
            throw new IllegalArgumentException(
                    "flashforge.outbox.retry.initial-delay must be positive, was " + initialDelay);
        }
        if (maxDelay == null || maxDelay.compareTo(initialDelay) < 0) {
            throw new IllegalArgumentException("flashforge.outbox.retry.max-delay must be at least initial-delay ("
                    + initialDelay + "), was " + maxDelay);
        }
        if (!(jitter >= 0 && jitter < 1)) {
            throw new IllegalArgumentException(
                    "flashforge.outbox.retry.jitter must be at least 0 and below 1, was " + jitter);
        }
    }
}
