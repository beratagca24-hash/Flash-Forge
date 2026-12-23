package com.flashforge.payment.domain;

import java.util.UUID;

import com.flashforge.shared.error.BusinessException;
import com.flashforge.shared.error.ErrorCode;

/** No payment attempt has this ID ({@code ApiSpecification.md} §7: {@code 404 PAYMENT_NOT_FOUND}). */
public final class PaymentNotFoundException extends BusinessException {

    public PaymentNotFoundException(UUID paymentAttemptId) {
        super(ErrorCode.PAYMENT_NOT_FOUND, "Payment attempt " + paymentAttemptId + " was not found.");
    }
}
