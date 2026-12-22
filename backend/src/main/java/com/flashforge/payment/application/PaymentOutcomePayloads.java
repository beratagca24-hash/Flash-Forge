package com.flashforge.payment.application;

import java.time.Instant;
import java.util.UUID;

/**
 * Payloads of the payment outcome events, schema version 1 ({@code Architecture.md} §6.9): IDs, the decline code
 * and the reconciliation deadline only — no customer data, no payment data.
 */
final class PaymentOutcomePayloads {

    private PaymentOutcomePayloads() {
    }

    /** {@code PaymentSucceeded} (T4). */
    record Succeeded(UUID orderId, UUID paymentAttemptId) {
    }

    /** {@code PaymentFailed} (T5). */
    record Failed(UUID orderId, UUID paymentAttemptId, String failureCode) {
    }

    /** {@code PaymentVoided} (T7). */
    record Voided(UUID orderId, UUID paymentAttemptId) {
    }

    /** {@code PaymentOutcomeUnknown} (T6, later T6'); {@code reason} is {@code AUTHORIZE_TIMEOUT} or {@code STALE_PENDING}. */
    record OutcomeUnknown(UUID orderId, UUID paymentAttemptId, String reason, Instant reconcileDeadlineAt) {
    }
}
