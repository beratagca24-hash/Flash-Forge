package com.flashforge.outbox.application;

import com.flashforge.shared.transaction.DatabaseFailures;

/**
 * The text stored in {@code outbox_events.last_error} (VARCHAR(1000), "no secrets", DatabaseDesign.md §3.11).
 *
 * <p>Database errors are described by exception type and SQLSTATE only: their messages can quote row values
 * ("Failing row contains ..."), i.e. payload or business data. Other failures keep their message, which handlers
 * keep free of secrets and personal data ({@link OutboxEventHandler}). Control characters become spaces, so the
 * text is one line; it is cut to 1000 characters (code points).
 */
final class OutboxErrors {

    static final int MAX_LENGTH = 1000;

    private OutboxErrors() {
    }

    static String describe(Throwable failure) {
        String sqlState = DatabaseFailures.sqlState(failure);
        String text;
        if (sqlState != null) {
            text = failure.getClass().getSimpleName() + " (SQLSTATE " + sqlState + ")";
        } else if (failure.getMessage() != null) {
            text = failure.getClass().getSimpleName() + ": " + failure.getMessage();
        } else {
            text = failure.getClass().getSimpleName();
        }
        return truncate(text.replaceAll("\\p{Cntrl}", " "));
    }

    static String truncate(String text) {
        if (text.codePointCount(0, text.length()) <= MAX_LENGTH) {
            return text;
        }
        return text.substring(0, text.offsetByCodePoints(0, MAX_LENGTH));
    }
}
