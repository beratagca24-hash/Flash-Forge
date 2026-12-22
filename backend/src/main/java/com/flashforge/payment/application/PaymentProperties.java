package com.flashforge.payment.application;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code flashforge.payment.*} ({@code Architecture.md} §6.5, §6.6, §9.5; default values ACCEPTED by ADR-006 and
 * ADR-010). Checked when the properties are bound, so the application does not start with an unusable value. The
 * gateway timeout is also checked against the worker lease (ADR-010 §3, O-17), through the payment handler's
 * {@code externalCallTimeout()} and by the reconciliation worker's configuration.
 *
 * @param gateway the payment provider client
 * @param reconciliation the schedule of an {@code UNKNOWN} attempt and the reconciliation worker (PAY-003)
 * @param stalePendingThreshold how long a dispatched attempt may stay {@code PENDING} before T6' makes it
 *     {@code UNKNOWN}, counted from {@code authorization_started_at}; positive, default 5 minutes (§6.5.2)
 * @param stalePendingRecovery the stale {@code PENDING} recovery worker (PAY-004)
 */
@ConfigurationProperties("flashforge.payment")
public record PaymentProperties(@DefaultValue Gateway gateway, @DefaultValue Reconciliation reconciliation,
        @DefaultValue("5m") Duration stalePendingThreshold, @DefaultValue StalePendingRecovery stalePendingRecovery) {

    public PaymentProperties {
        requirePositive(stalePendingThreshold, "flashforge.payment.stale-pending-threshold");
    }

    /** @param timeout the client timeout of one gateway call (connect + read); positive, default 3 seconds */
    public record Gateway(@DefaultValue("3s") Duration timeout) {

        public Gateway {
            requirePositive(timeout, "flashforge.payment.gateway.timeout");
        }
    }

    /**
     * {@code delay(k) = min(initial-delay × backoff-multiplier^k, max-delay) × U(1 − jitter, 1 + jitter)} before
     * the deadline, {@code void-retry-interval ± jitter} after it (§6.6).
     *
     * @param deadline how long after an attempt became {@code UNKNOWN} reconciliation queries before it voids;
     *     positive, default 15 minutes
     * @param initialDelay the nominal delay before the first reconciliation check; positive, default 30 seconds
     * @param jitter the relative jitter of every reconciliation delay: a uniform factor in
     *     {@code [1 − jitter, 1 + jitter]}; from 0 (inclusive) to 1 (exclusive), default 0.2
     * @param backoffMultiplier the growth of the delay per check; at least 1, default 2
     * @param maxDelay the longest delay between two checks before the deadline; positive, default 5 minutes
     * @param voidRetryInterval the nominal delay between two voids after the deadline; positive, default 5 minutes
     * @param enabled whether the reconciliation worker runs on its schedule; the test profile turns it off and tests
     *     run rounds themselves
     * @param interval the pause after a round of the worker; positive, default 5 seconds
     * @param maxPerPoll the most attempts one round claims, one claim at a time; at least 1, default 20
     */
    public record Reconciliation(@DefaultValue("15m") Duration deadline, @DefaultValue("30s") Duration initialDelay,
            @DefaultValue("0.2") double jitter, @DefaultValue("2") double backoffMultiplier,
            @DefaultValue("5m") Duration maxDelay, @DefaultValue("5m") Duration voidRetryInterval,
            @DefaultValue("true") boolean enabled, @DefaultValue("5s") Duration interval,
            @DefaultValue("20") int maxPerPoll) {

        public Reconciliation {
            requirePositive(deadline, "flashforge.payment.reconciliation.deadline");
            requirePositive(initialDelay, "flashforge.payment.reconciliation.initial-delay");
            if (!(jitter >= 0 && jitter < 1)) {
                throw new IllegalArgumentException(
                        "flashforge.payment.reconciliation.jitter must be at least 0 and below 1, was " + jitter);
            }
            if (initialDelay.multipliedBy(2).compareTo(deadline) > 0) {
                // The first check, jitter included (at most 2 × initial-delay), must come before the deadline.
                throw new IllegalArgumentException("flashforge.payment.reconciliation.initial-delay (" + initialDelay
                        + ") must be at most half the deadline (" + deadline + ")");
            }
            if (!(backoffMultiplier >= 1) || Double.isInfinite(backoffMultiplier)) {
                throw new IllegalArgumentException(
                        "flashforge.payment.reconciliation.backoff-multiplier must be at least 1, was "
                                + backoffMultiplier);
            }
            requirePositive(maxDelay, "flashforge.payment.reconciliation.max-delay");
            requirePositive(voidRetryInterval, "flashforge.payment.reconciliation.void-retry-interval");
            requirePositive(interval, "flashforge.payment.reconciliation.interval");
            if (maxPerPoll < 1) {
                throw new IllegalArgumentException(
                        "flashforge.payment.reconciliation.max-per-poll must be at least 1, was " + maxPerPoll);
            }
        }

        /** The ACCEPTED defaults of §6.6 with another deadline, initial delay and jitter (tests). */
        public static Reconciliation of(Duration deadline, Duration initialDelay, double jitter) {
            return new Reconciliation(deadline, initialDelay, jitter, 2, Duration.ofMinutes(5), Duration.ofMinutes(5),
                    true, Duration.ofSeconds(5), 20);
        }
    }

    /**
     * @param enabled whether the stale {@code PENDING} recovery worker runs on its schedule; the test profile turns
     *     it off and tests run rounds themselves
     * @param interval the pause after a round; positive, default 30 seconds (§9.5)
     * @param batchSize the most attempts one round locks, each in its own transaction; at least 1, default 100
     */
    public record StalePendingRecovery(@DefaultValue("true") boolean enabled,
            @DefaultValue("30s") Duration interval, @DefaultValue("100") int batchSize) {

        public StalePendingRecovery {
            requirePositive(interval, "flashforge.payment.stale-pending-recovery.interval");
            if (batchSize < 1) {
                throw new IllegalArgumentException(
                        "flashforge.payment.stale-pending-recovery.batch-size must be at least 1, was " + batchSize);
            }
        }
    }

    private static void requirePositive(Duration value, String name) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(name + " must be positive, was " + value);
        }
    }
}
