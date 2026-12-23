package com.flashforge.payment.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.flashforge.payment.domain.PaymentAttemptStatus;

/**
 * One row of the Admin payment list ({@code GET /admin/payments}, OPS-001): a payment attempt with its
 * reconciliation state, the amount as a string ({@code "1199.90"}). {@code VOIDED} and {@code FAILED} are distinct
 * statuses. Fields that do not apply to the status are {@code null} ({@code failureCode} outside {@code FAILED},
 * the reconciliation times outside {@code UNKNOWN}, {@code authorizationStartedAt} before the first dispatch).
 * {@code lastReconcileError} holds no secret ({@code DatabaseDesign.md} §3.9).
 */
public record AdminPaymentView(UUID paymentAttemptId, UUID orderId, int attemptNumber, String provider,
        PaymentAttemptStatus status, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount, String currency,
        String failureCode, Instant authorizationStartedAt, int authorizeRequestCount, int reconcileAttempts,
        Instant nextReconcileAt, Instant reconcileDeadlineAt, String lastReconcileError, Instant createdAt,
        Instant updatedAt) {
}
