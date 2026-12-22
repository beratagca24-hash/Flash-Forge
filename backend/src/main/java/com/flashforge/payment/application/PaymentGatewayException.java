package com.flashforge.payment.application;

/**
 * A {@link PaymentGateway} call that ended without a response. The subtype says what the caller may assume about
 * the provider: {@link PaymentRequestNotSentException} (no effect there) or {@link PaymentOutcomeUnknownException}
 * (possibly an effect). Messages contain no payment data.
 */
public abstract sealed class PaymentGatewayException extends RuntimeException
        permits PaymentRequestNotSentException, PaymentOutcomeUnknownException {

    private static final long serialVersionUID = 1L;

    protected PaymentGatewayException(String message, Throwable cause) {
        super(message, cause);
    }
}
