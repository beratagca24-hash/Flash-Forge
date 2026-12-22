package com.flashforge.payment.application;

/**
 * The request may have reached the payment provider, but no usable response arrived: client timeout, lost response
 * or an error at the provider. The provider may have decided (and even taken the money), so the caller must find
 * out by asking again with the same attempt ID — never by assuming a failure ({@code Architecture.md} §6.3: T6;
 * §6.6: R1).
 */
public final class PaymentOutcomeUnknownException extends PaymentGatewayException {

    private static final long serialVersionUID = 1L;

    public PaymentOutcomeUnknownException(String message) {
        super(message, null);
    }

    public PaymentOutcomeUnknownException(String message, Throwable cause) {
        super(message, cause);
    }
}
