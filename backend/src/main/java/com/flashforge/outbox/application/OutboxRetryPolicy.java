package com.flashforge.outbox.application;

import java.time.Duration;
import java.util.Objects;
import java.util.function.DoubleSupplier;

/**
 * When a failed outbox event is tried again, and when it is given up (OUT-004, {@code Architecture.md} §6.8). Pure
 * calculation; the randomness of the jitter is injected, so tests can pin it (ProjectRules §7).
 *
 * <p>{@code attemptCount} is the event's {@code attempt_count} after its claim, i.e. the number of the attempt that
 * just failed, from 1.
 */
public final class OutboxRetryPolicy {

    private final OutboxRetryProperties properties;
    private final DoubleSupplier random;

    /**
     * @param random uniform values in {@code [0, 1)}; called once per delay
     */
    public OutboxRetryPolicy(OutboxRetryProperties properties, DoubleSupplier random) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.random = Objects.requireNonNull(random, "random");
    }

    /**
     * The delay before the next attempt: {@code jitter(min(initialDelay × 2^(attemptCount − 1), maxDelay))}, the
     * jitter a uniform factor in {@code [1 − jitter, 1 + jitter]}. With the defaults: 10 s, 20 s, 40 s, 80 s, 160 s,
     * then 300 s, each ±20 %.
     */
    public Duration delayAfter(int attemptCount) {
        if (attemptCount < 1) {
            throw new IllegalArgumentException("attemptCount must be at least 1, was " + attemptCount);
        }
        long maxMillis = properties.maxDelay().toMillis();
        long nominal = properties.initialDelay().toMillis();
        // Doubling stops at the cap, so it never overflows.
        for (int doubling = 1; doubling < attemptCount && nominal < maxMillis; doubling++) {
            nominal *= 2;
        }
        nominal = Math.min(nominal, maxMillis);
        double factor = 1 - properties.jitter() + 2 * properties.jitter() * random.getAsDouble();
        return Duration.ofMillis(Math.round(nominal * factor));
    }

    /** Whether a failure of this attempt is final: {@code attemptCount ≥ maxAttempts} → {@code DEAD_LETTER}. */
    public boolean isLastAttempt(int attemptCount) {
        return attemptCount >= properties.maxAttempts();
    }

    /**
     * Whether a claim exceeded the attempt limit ({@code attemptCount > maxAttempts}): the previous attempts ended
     * without any result (crash, lease expiry), so the event is dead-lettered without running its handler again.
     */
    public boolean attemptsExceeded(int attemptCount) {
        return attemptCount > properties.maxAttempts();
    }

    public int maxAttempts() {
        return properties.maxAttempts();
    }
}
