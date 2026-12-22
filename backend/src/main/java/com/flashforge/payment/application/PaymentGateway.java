package com.flashforge.payment.application;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * The payment provider as the core sees it (PAY-001, ADR-008, {@code Architecture.md} §6.7). The core reaches the
 * provider only through this interface; the MVP provider is the in-process payment simulator.
 *
 * <p>Every operation is keyed by the payment attempt's ID, which the provider treats as the idempotency key: the
 * same ID always gets the same decision, and repeating {@code authorize} never creates a second payment (ADR-008
 * §5a). Every {@code authorize} for an attempt carries the same amount and currency ({@code Architecture.md} §6.0,
 * implementation rule 4).
 *
 * <p>Calls are network calls with a client timeout ({@code flashforge.payment.gateway.timeout}, 3 s): never make
 * one inside a database transaction. A call ends in exactly one of three ways:
 * <ul>
 *   <li>a response (the records of this interface);</li>
 *   <li>{@link PaymentRequestNotSentException}: the request certainly did not reach the provider, so it had no
 *       effect there and may simply be sent again;</li>
 *   <li>{@link PaymentOutcomeUnknownException}: the request may have reached the provider, but no response arrived
 *       (timeout, lost response, provider error). The provider's state is unknown until it is asked again with the
 *       same ID.</li>
 * </ul>
 * The correlation ID in the caller's MDC travels with the request (the in-process counterpart of the
 * {@code X-Correlation-ID} header).
 */
public interface PaymentGateway {

    /**
     * Asks the provider to authorize the attempt. The first request for an ID decides (by the provider's scenario);
     * every later one returns that decision.
     */
    Authorization authorize(UUID paymentAttemptId, BigDecimal amount, String currency);

    /** Reads the provider's state of the attempt, without changing it. */
    Query query(UUID paymentAttemptId);

    /**
     * Voids the attempt's authorization. A void before any authorize leaves a {@code VOIDED} tombstone, so a late
     * authorize is refused.
     */
    VoidResult voidAuthorization(UUID paymentAttemptId);

    /** The answer to {@code authorize}. */
    enum AuthorizationStatus {
        SUCCEEDED,
        /** Declined; {@link Authorization#failureCode()} says why. */
        FAILED,
        /** The provider has not decided yet. */
        PENDING,
        /** The attempt was voided before this request was processed (tombstone); no money was taken. */
        VOIDED,
        /** The ID is known with a different amount or currency; nothing changed (a programming error). */
        INVALID_REQUEST
    }

    /** The answer to {@code query}. */
    enum QueryStatus {
        /** The provider has never seen the ID. Not a decision: the request may still be on its way. */
        NOT_FOUND, PENDING, SUCCEEDED, FAILED, VOIDED
    }

    /** The answer to {@code void}. */
    enum VoidStatus {
        /** Voided now, or earlier. */
        VOIDED,
        /** The authorization had succeeded; a void cannot undo it. */
        ALREADY_SUCCEEDED,
        /** The authorization had been declined. */
        ALREADY_FAILED
    }

    /** @param failureCode the provider's decline code; present exactly when the status is {@code FAILED} */
    record Authorization(AuthorizationStatus status, String failureCode) {

        public Authorization {
            Objects.requireNonNull(status, "status");
            requireFailureCode(status == AuthorizationStatus.FAILED, failureCode);
        }
    }

    /** @param failureCode the provider's decline code; present exactly when the status is {@code FAILED} */
    record Query(QueryStatus status, String failureCode) {

        public Query {
            Objects.requireNonNull(status, "status");
            requireFailureCode(status == QueryStatus.FAILED, failureCode);
        }
    }

    /** @param failureCode the provider's decline code; present exactly when the status is {@code ALREADY_FAILED} */
    record VoidResult(VoidStatus status, String failureCode) {

        public VoidResult {
            Objects.requireNonNull(status, "status");
            requireFailureCode(status == VoidStatus.ALREADY_FAILED, failureCode);
        }
    }

    private static void requireFailureCode(boolean failed, String failureCode) {
        if (failed != (failureCode != null && !failureCode.isBlank())) {
            throw new IllegalArgumentException(failed ? "A decline needs a failure code"
                    : "Only a decline has a failure code, was " + failureCode);
        }
    }
}
