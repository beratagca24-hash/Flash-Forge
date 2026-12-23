package com.flashforge.payment.domain;

import java.util.UUID;

import com.flashforge.shared.error.BusinessException;
import com.flashforge.shared.error.ErrorCode;

/**
 * The attempt's reconciliation lease is held by somebody else, the worker or another manual trigger
 * ({@code Architecture.md} §6.10, {@code ApiSpecification.md} §5: {@code 409 RECONCILIATION_IN_PROGRESS}). Nothing
 * was called or written; the owner reconciles the attempt.
 */
public final class ReconciliationInProgressException extends BusinessException {

    public ReconciliationInProgressException(UUID paymentAttemptId) {
        super(ErrorCode.RECONCILIATION_IN_PROGRESS, "Payment attempt " + paymentAttemptId
                + " is being reconciled right now; try again later.");
    }
}
