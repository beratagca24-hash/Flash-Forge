package com.flashforge.payment.domain;

import java.util.UUID;

import com.flashforge.shared.error.BusinessException;
import com.flashforge.shared.error.ErrorCode;

/**
 * Only an {@code UNKNOWN} attempt can be reconciled ({@code Architecture.md} §6.10, {@code ApiSpecification.md} §5:
 * {@code 409 PAYMENT_NOT_RECONCILABLE}); a {@code PENDING} attempt has not been decided by the provider yet and a
 * terminal one already has its outcome.
 */
public final class PaymentNotReconcilableException extends BusinessException {

    public PaymentNotReconcilableException(UUID paymentAttemptId, PaymentAttemptStatus status) {
        super(ErrorCode.PAYMENT_NOT_RECONCILABLE, "Payment attempt " + paymentAttemptId + " is " + status
                + "; only an UNKNOWN attempt can be reconciled.");
    }
}
