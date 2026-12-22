package com.flashforge.outbox.application;

/**
 * A permanent failure of a handler (OUT-004): trying again cannot succeed, e.g. the payment gateway rejected the
 * request as invalid (Architecture.md §6.3, {@code INVALID_REQUEST}). The dispatcher moves the event to
 * {@code DEAD_LETTER} at once instead of scheduling a retry. The message is stored in {@code last_error} and must
 * not contain secrets or personal data.
 */
public class NonRetryableOutboxEventException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public NonRetryableOutboxEventException(String message) {
        super(message);
    }

    public NonRetryableOutboxEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
