package com.flashforge.shared.worker;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code flashforge.worker.*}: the lease of the workers that own a record across an external call (ADR-010 §2,
 * §3), and the worker pool's {@code statement_timeout}, which the lease rule needs.
 *
 * <p>The rule of ADR-010 §3 is checked per external call: {@code lease ≥ call timeout + statement_timeout + 5 s}
 * (one result or renewal transaction plus a safety margin). Every component that renews a lease before an external
 * call checks its own call timeout with {@link #requireCovers}; a violation stops the application from starting
 * (O-17). The constructor checks the rule for a worker without external calls.
 *
 * @param lease how long a claim or a renewal owns a record; default 30 seconds
 * @param statementTimeout the worker pool's {@code statement_timeout}; default 15 seconds. The worker pool's
 *     {@code connection-init-sql} takes its value from this property, so it is written in a form PostgreSQL
 *     accepts too (e.g. {@code 15s}, {@code 15000ms})
 */
@ConfigurationProperties("flashforge.worker")
public record WorkerLeaseProperties(@DefaultValue("30s") Duration lease,
        @DefaultValue("15s") Duration statementTimeout) {

    /** The safety margin of the rule (ADR-010 §3). */
    public static final Duration SAFETY_MARGIN = Duration.ofSeconds(5);

    public WorkerLeaseProperties {
        if (statementTimeout == null || statementTimeout.isNegative() || statementTimeout.isZero()) {
            throw new IllegalArgumentException(
                    "flashforge.worker.statement-timeout must be positive, was " + statementTimeout);
        }
        if (lease == null || lease.isNegative() || lease.isZero()) {
            throw new IllegalArgumentException("flashforge.worker.lease must be positive, was " + lease);
        }
        check(lease, Duration.ZERO, statementTimeout, "a worker without external calls");
    }

    /**
     * Checks the lease rule for one external call.
     *
     * @param callTimeout the client timeout of the call (connect + read); zero for no call
     * @param owner who makes the call, for the error message
     * @throws IllegalStateException if the lease is shorter than the rule requires
     */
    public void requireCovers(Duration callTimeout, String owner) {
        check(lease, callTimeout, statementTimeout, owner);
    }

    private static void check(Duration lease, Duration callTimeout, Duration statementTimeout, String owner) {
        if (callTimeout == null || callTimeout.isNegative()) {
            throw new IllegalStateException("The external call timeout of " + owner + " must not be negative, was "
                    + callTimeout);
        }
        Duration required = callTimeout.plus(statementTimeout).plus(SAFETY_MARGIN);
        if (lease.compareTo(required) < 0) {
            throw new IllegalStateException("flashforge.worker.lease (" + lease + ") must be at least the external"
                    + " call timeout (" + callTimeout + ") + the worker statement_timeout (" + statementTimeout
                    + ") + " + SAFETY_MARGIN + " safety margin = " + required + " for " + owner + " (ADR-010 §3)");
        }
    }
}
