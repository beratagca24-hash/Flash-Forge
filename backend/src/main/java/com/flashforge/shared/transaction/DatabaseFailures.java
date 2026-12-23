package com.flashforge.shared.transaction;

import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** Classifies database failures by the policy of ADR-011 §5. */
public final class DatabaseFailures {

    /** {@code deadlock_detected}, {@code serialization_failure}, {@code lock_not_available}. */
    private static final Set<String> RETRYABLE = Set.of("40P01", "40001", "55P03");

    /** {@code query_canceled}, raised by {@code statement_timeout}. */
    private static final String QUERY_CANCELED = "57014";

    private DatabaseFailures() {
    }

    /** The SQLSTATEs after which a transaction is run again (ADR-011 §5). */
    public static Set<String> retryableSqlStates() {
        return RETRYABLE;
    }

    /** Whether running the whole transaction again may succeed. */
    public static boolean isRetryable(Throwable failure) {
        String sqlState = sqlState(failure);
        return sqlState != null && RETRYABLE.contains(sqlState);
    }

    /**
     * Whether the failure means the database is temporarily overloaded: a retryable error, a statement
     * timeout, or no connection available from the pool. The client may try again later.
     */
    public static boolean isServiceBusy(Throwable failure) {
        return isRetryable(failure) || QUERY_CANCELED.equals(sqlState(failure))
                || find(failure, SQLTransientConnectionException.class) != null;
    }

    /** The SQLSTATE of the first {@link SQLException} in the cause chain, or {@code null}. */
    public static String sqlState(Throwable failure) {
        SQLException exception = find(failure, SQLException.class);
        return exception != null ? exception.getSQLState() : null;
    }

    private static <T extends Throwable> T find(Throwable failure, Class<T> type) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable current = failure; current != null && seen.add(current); current = current.getCause()) {
            if (type.isInstance(current)) {
                return type.cast(current);
            }
        }
        return null;
    }
}
