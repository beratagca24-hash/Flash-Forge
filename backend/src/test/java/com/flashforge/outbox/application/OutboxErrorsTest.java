package com.flashforge.outbox.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/** {@code last_error}: one line, at most 1000 characters, no database row values (DatabaseDesign.md §3.11). */
class OutboxErrorsTest {

    @Test
    void aFailureIsDescribedByTypeAndMessageOnOneLine() {
        assertThat(OutboxErrors.describe(new IllegalStateException("first\nsecond\tthird")))
                .isEqualTo("IllegalStateException: first second third");
        assertThat(OutboxErrors.describe(new IllegalStateException())).isEqualTo("IllegalStateException");
    }

    /** A database failure keeps only its type and SQLSTATE: its message can quote the failing row. */
    @Test
    void aDatabaseFailureKeepsOnlyItsSqlState() {
        DataIntegrityViolationException failure = new DataIntegrityViolationException("could not execute",
                new SQLException("Failing row contains (secret-value)", "23514"));

        assertThat(OutboxErrors.describe(failure))
                .isEqualTo("DataIntegrityViolationException (SQLSTATE 23514)")
                .doesNotContain("secret-value");
    }

    /** Cut at 1000 code points, never inside a surrogate pair. */
    @Test
    void aLongTextIsCutToAThousandCodePoints() {
        String emoji = "\uD83D\uDE00";
        String text = OutboxErrors.truncate("a" + emoji.repeat(1_200));

        assertThat(text.codePointCount(0, text.length())).isEqualTo(1000);
        assertThat(text).endsWith(emoji);
        assertThat(OutboxErrors.describe(new IllegalStateException("x".repeat(2_000)))).hasSize(1000);
        assertThat(OutboxErrors.truncate("short")).isEqualTo("short");
    }
}
