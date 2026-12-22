package com.flashforge.payment.application;

/**
 * What one reconciliation of a claimed attempt achieved ({@code Architecture.md} §6.6). The first four are the
 * {@code outcome} values of the manual trigger (§6.10, OPS-005).
 */
public enum ReconciliationResult {
    /** T4 applied. */
    SUCCEEDED,
    /** T5 applied. */
    FAILED,
    /** T7 applied. */
    VOIDED,
    /** No definite outcome: R1 rescheduled the attempt and released the lease. */
    STILL_UNKNOWN,
    /**
     * The claim lost its lease before a call or a write: nothing was called or written after that point; the new
     * owner (or the next claim) reconciles the attempt.
     */
    LEASE_LOST,
    /**
     * A write failed (e.g. the database was unreachable): the attempt keeps its lease and is claimed again when the
     * lease expires.
     */
    NOT_RECORDED
}
