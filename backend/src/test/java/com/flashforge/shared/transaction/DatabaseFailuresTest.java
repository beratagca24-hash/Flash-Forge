package com.flashforge.shared.transaction;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.orm.jpa.JpaSystemException;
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
    @ValueSource(strings = {"08000", "08003", "08006", "57P01", "57P02", "57P03"})
    void aLostConnectionIsBusyButNotRetryable(String sqlState) {
        RuntimeException failure = wrapped(sqlState);

        assertThat(DatabaseFailures.isConnectionLost(failure)).isTrue();
        assertThat(DatabaseFailures.isRetryable(failure)).isFalse();
        assertThat(DatabaseFailures.isServiceBusy(failure)).isTrue();
    }

    /** The rollback after a lost connection fails on the connection the pool has already evicted (TEST-009 X-02). */
    @Test
    void aRollbackOnTheEvictedConnectionIsALostConnection() {
        RuntimeException failure = new JpaSystemException(new RuntimeException("Unable to rollback against JDBC "
                + "Connection", new SQLException("Connection is closed")));

        assertThat(DatabaseFailures.isConnectionLost(failure)).isTrue();
        assertThat(DatabaseFailures.isRetryable(failure)).isFalse();
        assertThat(DatabaseFailures.isServiceBusy(failure)).isTrue();
    }

    @Test
    void anSqlExceptionWithoutStateIsNoLostConnection() {
        RuntimeException failure = new JpaSystemException(new RuntimeException(new SQLException("something else")));

        assertThat(DatabaseFailures.isConnectionLost(failure)).isFalse();
        assertThat(DatabaseFailures.isServiceBusy(failure)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"40P01", "57014", "57000", "58030", "23505", "XX000"})
    void otherStatesAreNoLostConnection(String sqlState) {
        assertThat(DatabaseFailures.isConnectionLost(wrapped(sqlState))).isFalse();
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
