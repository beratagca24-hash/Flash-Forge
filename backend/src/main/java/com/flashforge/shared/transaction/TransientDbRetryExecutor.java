package com.flashforge.shared.transaction;

import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * Runs a command transaction again when the database aborted it with a retryable error (ADR-011 §5).
 *
 * <p>The command must start its own transaction, for example by calling a {@link CommandTransaction}
 * method, and must have no effect outside the database. Each attempt is then a new transaction, and a
 * rolled-back attempt leaves nothing behind. Other failures, and the last retryable one, are rethrown
 * unchanged.
 */
@Component
public class TransientDbRetryExecutor {

    static final int MAX_ATTEMPTS = 3;

    private static final long BASE_BACKOFF_MILLIS = 50;

    /** {@code flashforge_db_transient_retry_total{sqlstate}} (Architecture.md §13). */
    static final String RETRY_METRIC = "flashforge.db.transient.retry";

    private static final Logger log = LoggerFactory.getLogger(TransientDbRetryExecutor.class);

    private final MeterRegistry meterRegistry;

    /** Registers the counter of every retryable SQLSTATE at 0, so the metric is visible before the first retry. */
    public TransientDbRetryExecutor(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
        for (String sqlState : DatabaseFailures.retryableSqlStates()) {
            meterRegistry.counter(RETRY_METRIC, "sqlstate", sqlState);
        }
    }

    /**
     * @throws IllegalStateException if called inside a transaction: the attempts would share it, and the
     *     first failure would already have aborted it
     */
    public <T> T call(Supplier<T> command) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("TransientDbRetryExecutor must be called outside a transaction");
        }
        for (int attempt = 1; ; attempt++) {
            try {
                return command.get();
            } catch (RuntimeException failure) {
                if (attempt == MAX_ATTEMPTS || !DatabaseFailures.isRetryable(failure)) {
                    throw failure;
                }
                String sqlState = DatabaseFailures.sqlState(failure);
                meterRegistry.counter(RETRY_METRIC, "sqlstate", sqlState).increment();
                log.debug("Retrying transaction after SQLSTATE {} (attempt {} of {})", sqlState, attempt,
                        MAX_ATTEMPTS);
                backOff(attempt, failure);
            }
        }
    }

    /** As {@link #call(Supplier)}, for a command without a result. */
    public void run(Runnable command) {
        call(() -> {
            command.run();
            return null;
        });
    }

    /** Full jitter: a random wait between 0 and 50 ms × 2^(attempt − 1). */
    private static void backOff(int attempt, RuntimeException failure) {
        long maxMillis = BASE_BACKOFF_MILLIS << (attempt - 1);
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(maxMillis + 1));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw failure;
        }
    }
}
