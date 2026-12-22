package com.flashforge.payment.application;

import java.time.Duration;
import java.util.Objects;
import java.util.function.DoubleSupplier;

/**
 * When an {@code UNKNOWN} attempt is checked by reconciliation ({@code Architecture.md} §6.6, ADR-006 §7). Pure
 * calculation; the randomness of the jitter is injected, so tests can pin it (ProjectRules §7). The times
 * themselves come from the database clock: the delays are added to {@code clock_timestamp()} in SQL (ADR-009), and
 * the SQL of R1 caps a delay before the deadline at the deadline ({@code LEAST(clock + delay, deadline)}).
 *
 * <p>Nominal time line (T6, no jitter): first check at +0:30 ({@link #firstCheckDelay()}), then
 * {@link #retryDelay(int)} with {@code k} = 1, 2, 3, 4 → +1:30, +3:30, +7:30, +12:30; the next delay (5 min) is
 * cut to the deadline, +15:00, where the void starts; afterwards {@link #voidRetryDelay()} every 5 minutes.
 */
public final class ReconciliationSchedule {

    private final PaymentProperties.Reconciliation properties;
    private final DoubleSupplier random;

    /** @param random uniform values in {@code [0, 1)}; called once per delay */
    public ReconciliationSchedule(PaymentProperties.Reconciliation properties, DoubleSupplier random) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.random = Objects.requireNonNull(random, "random");
    }

    /**
     * The delay from T6 to the first reconciliation check: {@code jitter(initial-delay)}, with the defaults 30 s
     * ± 20 %, i.e. 24–36 s ({@code next_reconcile_at = clock + jitter(30 sn)}, §6.0 T6).
     */
    public Duration firstCheckDelay() {
        return jittered(properties.initialDelay().toMillis());
    }

    /**
     * The delay of R1 before the deadline: {@code delay(k) = min(initial-delay × backoff-multiplier^k, max-delay)
     * × U(1 − jitter, 1 + jitter)} (§6.6), where {@code k} is {@code reconcile_attempts} after R1 counted this
     * check.
     *
     * @param k at least 1
     */
    public Duration retryDelay(int k) {
        if (k < 1) {
            throw new IllegalArgumentException("k counts the check being rescheduled and is at least 1, was " + k);
        }
        double nominal = Math.min(properties.initialDelay().toMillis() * Math.pow(properties.backoffMultiplier(), k),
                properties.maxDelay().toMillis());
        return jittered(nominal);
    }

    /** The delay of R1 after the deadline: {@code jitter(void-retry-interval)}, 4–6 min with the defaults. */
    public Duration voidRetryDelay() {
        return jittered(properties.voidRetryInterval().toMillis());
    }

    /** How long reconciliation queries before it voids, counted from the start of {@code UNKNOWN}. */
    public Duration deadline() {
        return properties.deadline();
    }

    private Duration jittered(double nominalMillis) {
        double factor = 1 - properties.jitter() + 2 * properties.jitter() * random.getAsDouble();
        return Duration.ofMillis(Math.round(nominalMillis * factor));
    }
}
