package com.flashforge.shared.error;

import com.flashforge.shared.transaction.DatabaseFailures;

/**
 * One-line descriptions of failures for error columns that must hold no secrets ({@code outbox_events.last_error},
 * {@code payment_attempts.last_reconcile_error}; DatabaseDesign.md §3.9, §3.11).
 *
 * <p>Database errors are described by exception type and SQLSTATE only: their messages can quote row values
 * ("Failing row contains ..."), i.e. payload or business data. Other failures keep their message, which the code
 * that throws them keeps free of secrets and personal data. Control characters become spaces, so the text is one
 * line; it is cut to the column's length in characters (code points).
 */
public final class FailureDescriptions {

    private FailureDescriptions() {
    }

    /** @param maxLength the column's length in characters; positive */
    public static String describe(Throwable failure, int maxLength) {
        String sqlState = DatabaseFailures.sqlState(failure);
        String text;
        if (sqlState != null) {
            text = failure.getClass().getSimpleName() + " (SQLSTATE " + sqlState + ")";
        } else if (failure.getMessage() != null) {
            text = failure.getClass().getSimpleName() + ": " + failure.getMessage();
        } else {
            text = failure.getClass().getSimpleName();
        }
        return truncate(text.replaceAll("\\p{Cntrl}", " "), maxLength);
    }

    /** @return {@code text}, cut to {@code maxLength} characters (code points) */
    public static String truncate(String text, int maxLength) {
        if (maxLength < 1) {
            throw new IllegalArgumentException("maxLength must be positive, was " + maxLength);
        }
        if (text.codePointCount(0, text.length()) <= maxLength) {
            return text;
        }
        return text.substring(0, text.offsetByCodePoints(0, maxLength));
    }
}
