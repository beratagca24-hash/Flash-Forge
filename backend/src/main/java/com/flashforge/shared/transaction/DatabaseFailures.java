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

    /** {@code admin_shutdown}, {@code crash_shutdown}, {@code cannot_connect_now}: the server ended the session. */
    private static final Set<String> SESSION_ENDED = Set.of("57P01", "57P02", "57P03");

    /** SQLSTATE class 08, {@code connection_exception}: the connection broke or could not be made. */
    private static final String CONNECTION_EXCEPTION_CLASS = "08";

    /**
     * HikariCP's message, without SQLSTATE, when a connection it has already evicted as broken is used again. After a
     * connection loss inside a transaction, the rollback fails with it and Spring throws that rollback failure instead
     * of the original {@code 57P01}/{@code 08xxx} (which it only logs).
     */
    private static final String POOL_CLOSED_CONNECTION = "Connection is closed";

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
     * Whether the failure means the database is temporarily unavailable: a retryable error, a statement timeout, no
     * connection available from the pool, or a lost connection (ADR-011 §5). The client may try again later.
     */
    public static boolean isServiceBusy(Throwable failure) {
        return isRetryable(failure) || QUERY_CANCELED.equals(sqlState(failure))
                || find(failure, SQLTransientConnectionException.class) != null || isConnectionLost(failure);
    }

    /**
     * Whether the connection was lost: broken ({@code 08xxx}) or ended by the server ({@code 57P01} – {@code 57P03}).
     * Not retryable: a connection lost during {@code COMMIT} leaves the outcome unknown, so only the client, with its
     * idempotency key, may send the request again (ADR-011 §5, addendum 26.12.2026).
     */
    public static boolean isConnectionLost(Throwable failure) {
        SQLException exception = find(failure, SQLException.class);
        if (exception == null) {
            return false;
        }
        String sqlState = exception.getSQLState();
        if (sqlState == null) {
            return POOL_CLOSED_CONNECTION.equals(exception.getMessage());
        }
        return sqlState.startsWith(CONNECTION_EXCEPTION_CLASS) || SESSION_ENDED.contains(sqlState);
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
