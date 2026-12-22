package com.flashforge.payment.application;

/**
 * The request certainly did not reach the payment provider (no connection, or the client gave up before sending):
 * it had no effect there and may be sent again (O-12, {@code Architecture.md} §6.3: "Bağlantı kurulamadı"). Not a
 * timeout: a request that may have been sent is a {@link PaymentOutcomeUnknownException}.
 */
public final class PaymentRequestNotSentException extends PaymentGatewayException {

    private static final long serialVersionUID = 1L;

    public PaymentRequestNotSentException(String message) {
        super(message, null);
    }

    public PaymentRequestNotSentException(String message, Throwable cause) {
        super(message, cause);
    }
}
