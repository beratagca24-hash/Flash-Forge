package com.flashforge.payment.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * An {@code UNKNOWN} attempt that reconciliation has leased ({@code Architecture.md} §6.6, ADR-010 §2): what the
 * claim returned, and the claim's token, which every later write of this owner carries.
 *
 * @param amount and {@code currency}: what a repeated {@code authorize} carries (§6.0, rule 4)
 * @param reconcileAttempts {@code reconcile_attempts} before this check
 * @param deadlinePassed whether {@code reconcile_deadline_at} had passed when the attempt was claimed (database
 *     clock): then reconciliation voids instead of querying
 * @param correlationId the attempt's stored correlation ID, {@code null} if it has none
 * @param leaseToken the claim's fencing token ({@code locked_by})
 */
public record ClaimedAttempt(UUID id, BigDecimal amount, String currency, int reconcileAttempts,
        Instant reconcileDeadlineAt, boolean deadlinePassed, String correlationId, String leaseToken) {

    public ClaimedAttempt {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(reconcileDeadlineAt, "reconcileDeadlineAt");
        Objects.requireNonNull(leaseToken, "leaseToken");
    }

    @Override
    public String toString() {
        return "payment attempt " + id + " (reconcile attempt " + (reconcileAttempts + 1)
                + (deadlinePassed ? ", deadline passed" : "") + ")";
    }
}
