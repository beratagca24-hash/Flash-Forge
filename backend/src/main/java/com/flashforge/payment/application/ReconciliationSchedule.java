package com.flashforge.payment.application;

import java.time.Duration;
import java.util.Objects;
import java.util.function.DoubleSupplier;

/**
 * When an {@code UNKNOWN} attempt is checked by reconciliation ({@code Architecture.md} §6.6, ADR-006 §7). Pure
 * calculation; the randomness of the jitter is injected, so tests can pin it (ProjectRules §7). The times
 * themselves come from the database clock: the delays are added to {@code clock_timestamp()} in SQL (ADR-009).
 *
 * <p>PAY-002 needs only the first check of T6; the backoff of R1 ({@code delay(k)}) belongs to PAY-003.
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
        double factor = 1 - properties.jitter() + 2 * properties.jitter() * random.getAsDouble();
        return Duration.ofMillis(Math.round(properties.initialDelay().toMillis() * factor));
    }

    /** How long reconciliation queries before it voids, counted from the start of {@code UNKNOWN}. */
    public Duration deadline() {
        return properties.deadline();
    }
}
