package com.flashforge.shared.transaction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class TransientDbRetryExecutorTest {

    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
    private final TransientDbRetryExecutor executor = new TransientDbRetryExecutor(meterRegistry);
    private final AtomicInteger attempts = new AtomicInteger();

    @ParameterizedTest
    @ValueSource(strings = {"40P01", "40001", "55P03"})
    void retriesARetryableFailureAndReturnsTheResult(String sqlState) {
        String result = executor.call(() -> {
            if (attempts.incrementAndGet() < 3) {
                throw failure(sqlState);
            }
            return "done";
        });

        assertThat(result).isEqualTo("done");
        assertThat(attempts).hasValue(3);
        assertThat(retries(sqlState)).isEqualTo(2);
    }

    @Test
    void stopsAfterThreeAttemptsAndRethrowsTheLastFailure() {
        RuntimeException last = failure("55P03");

        assertThatThrownBy(() -> executor.run(() -> {
            if (attempts.incrementAndGet() < 3) {
                throw failure("55P03");
            }
            throw last;
        })).isSameAs(last);

        assertThat(attempts).hasValue(TransientDbRetryExecutor.MAX_ATTEMPTS);
        assertThat(retries("55P03")).isEqualTo(2);
    }

    @Test
    void doesNotRetryAStatementTimeout() {
        assertRunsOnce(failure("57014"));
    }

    @Test
    void doesNotRetryAnExhaustedPool() {
        assertRunsOnce(new CannotCreateTransactionException("no connection",
                new SQLTransientConnectionException("Connection is not available")));
    }

    @Test
    void doesNotRetryAConstraintViolation() {
        assertRunsOnce(failure("23505"));
    }

    @Test
    void doesNotRetryAnErrorUnrelatedToTheDatabase() {
        assertRunsOnce(new IllegalArgumentException("bug"));
    }

    @Test
    void refusesToRunInsideATransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> executor.run(attempts::incrementAndGet))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }

        assertThat(attempts).hasValue(0);
    }

    private void assertRunsOnce(RuntimeException failure) {
        assertThatThrownBy(() -> executor.run(() -> {
            attempts.incrementAndGet();
            throw failure;
        })).isSameAs(failure);

        assertThat(attempts).hasValue(1);
        assertThat(meterRegistry.find("flashforge.db.transient.retry").counters())
                .hasSize(3)
                .allSatisfy(counter -> assertThat(counter.count()).isZero());
    }

    private double retries(String sqlState) {
        return meterRegistry.get("flashforge.db.transient.retry").tag("sqlstate", sqlState).counter().count();
    }

    private static RuntimeException failure(String sqlState) {
        return new DataAccessResourceFailureException("database error", new SQLException("error", sqlState));
    }
}
