package com.flashforge.outbox.application;

import com.flashforge.shared.error.FailureDescriptions;

/**
 * The text stored in {@code outbox_events.last_error} (VARCHAR(1000), "no secrets", DatabaseDesign.md §3.11): the
 * rules of {@link FailureDescriptions} — database errors by type and SQLSTATE only, other failures by type and
 * message, which handlers keep free of secrets and personal data ({@link OutboxEventHandler}); one line, at most
 * 1000 characters (code points).
 */
final class OutboxErrors {

    static final int MAX_LENGTH = 1000;

    private OutboxErrors() {
    }

    static String describe(Throwable failure) {
        return FailureDescriptions.describe(failure, MAX_LENGTH);
    }

    static String truncate(String text) {
        return FailureDescriptions.truncate(text, MAX_LENGTH);
    }
}
