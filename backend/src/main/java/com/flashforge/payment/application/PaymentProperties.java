package com.flashforge.payment.application;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code flashforge.payment.*} ({@code Architecture.md} §6.6, default values ACCEPTED by ADR-006 and ADR-010). Checked
 * when the properties are bound, so the application does not start with an unusable value. The gateway timeout is
 * also checked against the worker lease (ADR-010 §3, O-17) through the payment handler's
 * {@code externalCallTimeout()}.
 *
 * <p>PAY-002 needs the gateway timeout and the start of the reconciliation schedule (T6); the other
 * reconciliation settings of §6.6 come with PAY-003 and PAY-004.
 *
 * @param gateway the payment provider client
 * @param reconciliation the schedule of an {@code UNKNOWN} attempt
 */
@ConfigurationProperties("flashforge.payment")
public record PaymentProperties(@DefaultValue Gateway gateway, @DefaultValue Reconciliation reconciliation) {

    /** @param timeout the client timeout of one gateway call (connect + read); positive, default 3 seconds */
    public record Gateway(@DefaultValue("3s") Duration timeout) {

        public Gateway {
            requirePositive(timeout, "flashforge.payment.gateway.timeout");
        }
    }

    /**
     * @param deadline how long after an attempt became {@code UNKNOWN} reconciliation queries before it voids;
     *     positive, default 15 minutes
     * @param initialDelay the nominal delay before the first reconciliation check; positive, default 30 seconds
     * @param jitter the relative jitter of every reconciliation delay: a uniform factor in
     *     {@code [1 − jitter, 1 + jitter]}; from 0 (inclusive) to 1 (exclusive), default 0.2
     */
    public record Reconciliation(@DefaultValue("15m") Duration deadline, @DefaultValue("30s") Duration initialDelay,
            @DefaultValue("0.2") double jitter) {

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
        }
    }

    private static void requirePositive(Duration value, String name) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(name + " must be positive, was " + value);
        }
    }
}
