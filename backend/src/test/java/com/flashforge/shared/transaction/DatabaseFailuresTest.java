package com.flashforge.shared.transaction;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;

class DatabaseFailuresTest {

    @ParameterizedTest
    @ValueSource(strings = {"40P01", "40001", "55P03"})
    void retryableStatesAreRetryableAndBusy(String sqlState) {
        RuntimeException failure = wrapped(sqlState);

        assertThat(DatabaseFailures.isRetryable(failure)).isTrue();
        assertThat(DatabaseFailures.isServiceBusy(failure)).isTrue();
        assertThat(DatabaseFailures.sqlState(failure)).isEqualTo(sqlState);
    }

    @Test
    void aStatementTimeoutIsBusyButNotRetryable() {
        RuntimeException failure = wrapped("57014");

        assertThat(DatabaseFailures.isRetryable(failure)).isFalse();
        assertThat(DatabaseFailures.isServiceBusy(failure)).isTrue();
    }

    @Test
    void anExhaustedPoolIsBusyButNotRetryable() {
        RuntimeException failure = new CannotCreateTransactionException("no connection",
                new SQLTransientConnectionException("flashforge-http - Connection is not available"));

        assertThat(DatabaseFailures.isRetryable(failure)).isFalse();
        assertThat(DatabaseFailures.isServiceBusy(failure)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"23505", "23514", "23503", "42P01"})
    void constraintAndProgrammingErrorsAreNeither(String sqlState) {
        RuntimeException failure = wrapped(sqlState);

        assertThat(DatabaseFailures.isRetryable(failure)).isFalse();
        assertThat(DatabaseFailures.isServiceBusy(failure)).isFalse();
    }

    @Test
    void aFailureWithoutSqlExceptionHasNoState() {
        IllegalStateException failure = new IllegalStateException("not a database error");

        assertThat(DatabaseFailures.sqlState(failure)).isNull();
        assertThat(DatabaseFailures.isServiceBusy(failure)).isFalse();
    }

    private static RuntimeException wrapped(String sqlState) {
        return new DataAccessResourceFailureException("wrapper",
                new RuntimeException("middle", new SQLException("database error", sqlState)));
    }
}
