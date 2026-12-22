package com.flashforge.payment.domain;

/**
 * {@code payment_attempts.status}, also the {@code paymentStatus} of the order API ({@code ApiSpecification.md}
 * §4.8). The transitions between these values are defined only in {@code Architecture.md} §6.0 (ADR-006);
 * terminal: {@code SUCCEEDED}, {@code FAILED}, {@code VOIDED}.
 */
public enum PaymentAttemptStatus {
    PENDING, UNKNOWN, SUCCEEDED, FAILED, VOIDED
}
