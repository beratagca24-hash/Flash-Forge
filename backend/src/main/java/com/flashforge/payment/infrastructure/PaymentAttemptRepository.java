package com.flashforge.payment.infrastructure;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.flashforge.payment.domain.PaymentAttemptStatus;

/**
 * JDBC access to {@code payment_attempts}. The table is written only through JDBC (ADR-011); no JPA entity maps
 * it. Methods join the caller's transaction.
 */
@Repository
public class PaymentAttemptRepository {

    /** The only provider of the MVP ({@code ck_payment_attempts_provider}). */
    private static final String PROVIDER = "SIMULATED";

    private final JdbcClient jdbcClient;

    public PaymentAttemptRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /**
     * Inserts a {@code PENDING} attempt that was never sent to the provider: {@code authorization_started_at}
     * is {@code NULL} and {@code authorize_request_count} 0 until the first dispatch (D0, PAY-002); no lease, no
     * reconciliation schedule.
     *
     * @param correlationId the creating request's correlation ID, {@code null} outside a request
     */
    public void insertPending(UUID id, UUID orderId, int attemptNumber, BigDecimal amount, String currency,
            String correlationId) {
        jdbcClient.sql("""
                        INSERT INTO payment_attempts (id, order_id, attempt_number, provider, status, amount, currency,
                                                      correlation_id)
                        VALUES (:id, :orderId, :attemptNumber, :provider, :status, :amount, :currency, :correlationId)
                        """)
                .param("id", id)
                .param("orderId", orderId)
                .param("attemptNumber", attemptNumber)
                .param("provider", PROVIDER)
                .param("status", PaymentAttemptStatus.PENDING.name())
                .param("amount", amount)
                .param("currency", currency)
                .param("correlationId", correlationId)
                .update();
    }

    /**
     * The attempt part of the dispatch record D0 ({@code Architecture.md} §6.3, step 2): {@code
     * authorization_started_at} is set once (the first dispatch) and {@code authorize_request_count} counts every
     * dispatch, only while the attempt has one of the {@code sources} statuses.
     *
     * @return the attempt's order, amount and currency if the row changed; empty if the guard did not hold
     */
    public Optional<DispatchedAttempt> recordDispatch(UUID id, Collection<PaymentAttemptStatus> sources) {
        return jdbcClient.sql("""
                        UPDATE payment_attempts
                           SET authorization_started_at = COALESCE(authorization_started_at, clock_timestamp()),
                               authorize_request_count = authorize_request_count + 1,
                               updated_at = clock_timestamp()
                         WHERE id = :id AND status IN (:sources)
                        RETURNING order_id, amount, currency
                        """)
                .param("id", id)
                .param("sources", names(sources))
                .query((rs, rowNum) -> new DispatchedAttempt(rs.getObject("order_id", UUID.class),
                        rs.getBigDecimal("amount"), rs.getString("currency")))
                .optional();
    }

    /**
     * A terminal transition of the attempt (T4, T5, T7 of {@code Architecture.md} §6.0) as a conditional UPDATE whose
     * WHERE clause is the guard. Clears the lease in the same statement (DatabaseDesign.md §3.9: terminal
     * transitions clear it; {@code ck_payment_attempts_lease_only_unknown}).
     *
     * @param target {@code SUCCEEDED}, {@code FAILED} or {@code VOIDED}
     * @param failureCode required for {@code FAILED}, {@code null} otherwise ({@code ck_payment_attempts_failure_code})
     * @return the attempt's order if the row changed; empty if the guard did not hold
     */
    public Optional<UUID> markTerminal(UUID id, PaymentAttemptStatus target, String failureCode,
            Collection<PaymentAttemptStatus> sources) {
        return jdbcClient.sql("""
                        UPDATE payment_attempts
                           SET status = :target, failure_code = :failureCode,
                               locked_by = NULL, locked_at = NULL, locked_until = NULL,
                               updated_at = clock_timestamp()
                         WHERE id = :id AND status IN (:sources)
                        RETURNING order_id
                        """)
                .param("id", id)
                .param("target", target.name())
                .param("failureCode", failureCode)
                .param("sources", names(sources))
                .query(UUID.class)
                .optional();
    }

    /**
     * A terminal transition of an {@code UNKNOWN} attempt under reconciliation's lease (T4, T5, T7 from
     * {@code UNKNOWN}; {@code Architecture.md} §6.6 "Sonuç transaction'ı"): the guard is {@code status = 'UNKNOWN'
     * AND locked_by = :token}, so an owner that lost its lease changes nothing (ADR-010 §2). No expiry check: as
     * long as the token is unchanged nobody else has claimed the attempt. Clears the lease in the same statement
     * ({@code ck_payment_attempts_lease_only_unknown}, {@code ck_payment_attempts_lease_complete}).
     *
     * @param failureCode required for {@code FAILED}, {@code null} otherwise
     * @return the attempt's order if the row changed; empty if the guard did not hold
     */
    public Optional<UUID> markTerminalLeased(UUID id, PaymentAttemptStatus target, String failureCode,
            String token) {
        return jdbcClient.sql("""
                        UPDATE payment_attempts
                           SET status = :target, failure_code = :failureCode,
                               locked_by = NULL, locked_at = NULL, locked_until = NULL,
                               updated_at = clock_timestamp()
                         WHERE id = :id AND status = :unknown AND locked_by = :token
                        RETURNING order_id
                        """)
                .param("id", id)
                .param("target", target.name())
                .param("failureCode", failureCode)
                .param("unknown", PaymentAttemptStatus.UNKNOWN.name())
                .param("token", Objects.requireNonNull(token, "token"))
                .query(UUID.class)
                .optional();
    }

    /**
     * Transitions T6 and T6' ({@code Architecture.md} §6.0, §6.5.2): {@code PENDING} → {@code UNKNOWN} with the
     * reconciliation schedule, both relative to the database clock: {@code reconcile_deadline_at = clock +
     * deadline}, {@code next_reconcile_at = clock + firstCheckDelay} (T6' passes zero). The guard also requires
     * {@code authorization_started_at IS NOT NULL}: an attempt that was never dispatched (A0) never becomes
     * {@code UNKNOWN} (§6.5; {@code ck_payment_attempts_dispatched_before_outcome}).
     *
     * @return the attempt's order and its deadline if the row changed; empty if the guard did not hold
     */
    public Optional<UnknownAttempt> markUnknown(UUID id, Duration deadline, Duration firstCheckDelay,
            Collection<PaymentAttemptStatus> sources) {
        return jdbcClient.sql("""
                        UPDATE payment_attempts
                           SET status = :unknown,
                               reconcile_deadline_at = clock_timestamp() + :deadlineMillis * interval '1 millisecond',
                               next_reconcile_at = clock_timestamp() + :delayMillis * interval '1 millisecond',
                               updated_at = clock_timestamp()
                         WHERE id = :id AND status IN (:sources) AND authorization_started_at IS NOT NULL
                        RETURNING order_id, reconcile_deadline_at
                        """)
                .param("id", id)
                .param("unknown", PaymentAttemptStatus.UNKNOWN.name())
                .param("deadlineMillis", deadline.toMillis())
                .param("delayMillis", firstCheckDelay.toMillis())
                .param("sources", names(sources))
                .query((rs, rowNum) -> new UnknownAttempt(rs.getObject("order_id", UUID.class),
                        rs.getObject("reconcile_deadline_at", OffsetDateTime.class).toInstant()))
                .optional();
    }

    /**
     * The reconciliation claim of {@code Architecture.md} §6.6 (ADR-010 §2): one statement that leases exactly one
     * attempt — the {@code UNKNOWN} attempt due first ({@code next_reconcile_at <= statement_timestamp()}) whose
     * lease is free or expired — with a new token, {@code locked_at} and {@code locked_until} on the database clock.
     * {@code SKIP LOCKED} passes over an attempt that another claim or transition holds at this moment.
     * {@code deadline_passed} is decided on the claimed row with {@code clock_timestamp()}.
     *
     * @return the claimed attempt, or empty if none is due
     */
    public Optional<ClaimedAttemptRow> claimNextDue(String token, Duration lease) {
        return jdbcClient.sql("""
                        UPDATE payment_attempts
                           SET locked_by = :token, locked_at = clock_timestamp(),
                               locked_until = clock_timestamp() + :leaseMillis * interval '1 millisecond',
                               updated_at = clock_timestamp()
                         WHERE id = (SELECT id FROM payment_attempts
                                      WHERE status = :unknown
                                        AND next_reconcile_at <= statement_timestamp()
                                        AND (locked_until IS NULL OR locked_until < statement_timestamp())
                                      ORDER BY next_reconcile_at
                                      LIMIT 1
                                      FOR UPDATE SKIP LOCKED)
                        RETURNING id, amount, currency, reconcile_attempts, reconcile_deadline_at,
                                  (clock_timestamp() >= reconcile_deadline_at) AS deadline_passed, correlation_id,
                                  locked_by
                        """)
                .param("token", Objects.requireNonNull(token, "token"))
                .param("leaseMillis", lease.toMillis())
                .param("unknown", PaymentAttemptStatus.UNKNOWN.name())
                .query((rs, rowNum) -> new ClaimedAttemptRow(rs.getObject("id", UUID.class),
                        rs.getBigDecimal("amount"), rs.getString("currency"), rs.getInt("reconcile_attempts"),
                        rs.getObject("reconcile_deadline_at", OffsetDateTime.class).toInstant(),
                        rs.getBoolean("deadline_passed"), rs.getString("correlation_id"), rs.getString("locked_by")))
                .optional();
    }

    /**
     * The claim of the manual trigger ({@code Architecture.md} §6.10, OPS-005): the same lease columns and the same
     * token rule as {@link #claimNextDue}, for one given attempt, whenever it is due: {@code status = 'UNKNOWN'} and
     * its lease free or expired. Unlike the worker's claim it waits for a row lock instead of skipping the row (the
     * session's {@code lock_timeout} bounds the wait), so the guard is decided on the latest committed row.
     *
     * @return the claimed attempt, or empty if it does not exist, is not {@code UNKNOWN} or is leased by somebody
     */
    public Optional<ClaimedAttemptRow> claimById(UUID id, String token, Duration lease) {
        return jdbcClient.sql("""
                        UPDATE payment_attempts
                           SET locked_by = :token, locked_at = clock_timestamp(),
                               locked_until = clock_timestamp() + :leaseMillis * interval '1 millisecond',
                               updated_at = clock_timestamp()
                         WHERE id = :id AND status = :unknown
                           AND (locked_until IS NULL OR locked_until < clock_timestamp())
                        RETURNING id, amount, currency, reconcile_attempts, reconcile_deadline_at,
                                  (clock_timestamp() >= reconcile_deadline_at) AS deadline_passed, correlation_id,
                                  locked_by
                        """)
                .param("id", id)
                .param("token", Objects.requireNonNull(token, "token"))
                .param("leaseMillis", lease.toMillis())
                .param("unknown", PaymentAttemptStatus.UNKNOWN.name())
                .query((rs, rowNum) -> new ClaimedAttemptRow(rs.getObject("id", UUID.class),
                        rs.getBigDecimal("amount"), rs.getString("currency"), rs.getInt("reconcile_attempts"),
                        rs.getObject("reconcile_deadline_at", OffsetDateTime.class).toInstant(),
                        rs.getBoolean("deadline_passed"), rs.getString("correlation_id"), rs.getString("locked_by")))
                .optional();
    }

    /** @return the attempt's status; empty if there is no such attempt */
    public Optional<PaymentAttemptStatus> findStatus(UUID id) {
        return jdbcClient.sql("SELECT status FROM payment_attempts WHERE id = :id")
                .param("id", id)
                .query((rs, rowNum) -> PaymentAttemptStatus.valueOf(rs.getString("status")))
                .optional();
    }

    /**
     * The earliest moment reconciliation can claim an {@code UNKNOWN} attempt again: its {@code next_reconcile_at},
     * or the end of a lease that is still held if that is later.
     *
     * @return empty if the attempt is not {@code UNKNOWN} (any more)
     */
    public Optional<Instant> findNextCheckAt(UUID id) {
        return jdbcClient.sql("""
                        SELECT GREATEST(next_reconcile_at, locked_until) AS next_check_at
                          FROM payment_attempts
                         WHERE id = :id AND status = :unknown
                        """)
                .param("id", id)
                .param("unknown", PaymentAttemptStatus.UNKNOWN.name())
                .query((rs, rowNum) -> rs.getObject("next_check_at", OffsetDateTime.class).toInstant())
                .optional();
    }

    /**
     * The overdue attempts of {@code Architecture.md} §6.10 ({@code status = 'UNKNOWN'} and the deadline passed),
     * for {@code flashforge_payment_reconciliation_overdue} and {@code ..._overdue_oldest_age_seconds} (§13): their
     * number, and how long ago the oldest deadline passed, in seconds (0 if there is none). A scan, so it compares
     * with {@code statement_timestamp()} (§9.1) and can use {@code ix_payment_attempts_unknown_deadline}.
     */
    public OverdueSummary overdueSummary() {
        return jdbcClient.sql("""
                        SELECT count(*) AS overdue,
                               COALESCE(EXTRACT(EPOCH FROM statement_timestamp() - min(reconcile_deadline_at)), 0)
                                   AS oldest_age_seconds
                          FROM payment_attempts
                         WHERE status = :unknown AND reconcile_deadline_at < statement_timestamp()
                        """)
                .param("unknown", PaymentAttemptStatus.UNKNOWN.name())
                .query((rs, rowNum) -> new OverdueSummary(rs.getLong("overdue"), rs.getDouble("oldest_age_seconds")))
                .single();
    }

    /**
     * The lease renewal of reconciliation right before an external call (§6.6, ADR-010 §3): only the token's owner,
     * only while the lease is still valid and the attempt still {@code UNKNOWN}; an expired lease is never revived,
     * even with the same token. Before the {@code authorize} that follows a {@code NOT_FOUND}, the same statement
     * counts the request ({@code authorize_request_count + 1}, §6.6).
     *
     * @return 1, or 0 if the lease was lost or has expired: then the call must not be made
     */
    public int renewLease(UUID id, String token, Duration lease, boolean countsAuthorize) {
        return jdbcClient.sql("""
                        UPDATE payment_attempts
                           SET locked_until = clock_timestamp() + :leaseMillis * interval '1 millisecond',
                               authorize_request_count = authorize_request_count + :authorizeIncrement,
                               updated_at = clock_timestamp()
                         WHERE id = :id AND status = :unknown
                           AND locked_by = :token AND locked_until > clock_timestamp()
                        """)
                .param("id", id)
                .param("token", Objects.requireNonNull(token, "token"))
                .param("leaseMillis", lease.toMillis())
                .param("authorizeIncrement", countsAuthorize ? 1 : 0)
                .param("unknown", PaymentAttemptStatus.UNKNOWN.name())
                .update();
    }

    /**
     * R1 ({@code Architecture.md} §6.0, §6.6): no definite outcome — {@code reconcile_attempts + 1}, the next check
     * at {@code LEAST(clock + delay, reconcile_deadline_at)} before the deadline and at {@code clock +
     * voidRetryDelay} after it, {@code last_reconcile_error}, and the lease released (all three columns), only while
     * the token still owns the attempt.
     *
     * @param error at most 500 characters, no secrets; {@code null} for none
     * @return the new {@code next_reconcile_at}, or empty if the lease was lost
     */
    public Optional<Instant> reschedule(UUID id, String token, Duration delay, Duration voidRetryDelay,
            String error) {
        return jdbcClient.sql("""
                        UPDATE payment_attempts
                           SET reconcile_attempts = reconcile_attempts + 1,
                               next_reconcile_at = CASE
                                   WHEN clock_timestamp() < reconcile_deadline_at
                                     THEN LEAST(clock_timestamp() + :delayMillis * interval '1 millisecond',
                                                reconcile_deadline_at)
                                   ELSE clock_timestamp() + :voidRetryMillis * interval '1 millisecond'
                               END,
                               last_reconcile_error = :error,
                               locked_by = NULL, locked_at = NULL, locked_until = NULL,
                               updated_at = clock_timestamp()
                         WHERE id = :id AND status = :unknown AND locked_by = :token
                        RETURNING next_reconcile_at
                        """)
                .param("id", id)
                .param("token", Objects.requireNonNull(token, "token"))
                .param("delayMillis", delay.toMillis())
                .param("voidRetryMillis", voidRetryDelay.toMillis())
                .param("error", error)
                .param("unknown", PaymentAttemptStatus.UNKNOWN.name())
                .query((rs, rowNum) -> rs.getObject("next_reconcile_at", OffsetDateTime.class).toInstant())
                .optional();
    }

    /**
     * The scan of the stale {@code PENDING} recovery (T6', {@code Architecture.md} §6.5.2, ADR-010 §1): locks the
     * dispatched {@code PENDING} attempt whose dispatch started first, if it started at least {@code threshold}
     * before {@code statement_timestamp()}, with {@code FOR UPDATE SKIP LOCKED}. An attempt that was never
     * dispatched ({@code authorization_started_at IS NULL}, A0) is never selected. Runs inside the caller's
     * transaction, which keeps the lock until it commits.
     *
     * @param excluded attempts to pass over in this scan
     * @return the locked attempt, or empty if none is stale
     */
    public Optional<StaleAttemptRow> lockNextStalePending(Duration threshold, Collection<UUID> excluded) {
        String exclusion = excluded.isEmpty() ? "" : "AND id NOT IN (:excluded)";
        JdbcClient.StatementSpec statement = jdbcClient.sql("""
                        SELECT id, correlation_id
                          FROM payment_attempts
                         WHERE status = :pending
                           AND authorization_started_at IS NOT NULL
                           AND authorization_started_at <= statement_timestamp() - :thresholdMillis * interval '1 millisecond'
                           %s
                         ORDER BY authorization_started_at
                         LIMIT 1
                         FOR UPDATE SKIP LOCKED
                        """.formatted(exclusion))
                .param("pending", PaymentAttemptStatus.PENDING.name())
                .param("thresholdMillis", threshold.toMillis());
        if (!excluded.isEmpty()) {
            statement = statement.param("excluded", List.copyOf(excluded));
        }
        return statement.query((rs, rowNum) -> new StaleAttemptRow(rs.getObject("id", UUID.class),
                rs.getString("correlation_id"))).optional();
    }

    /**
     * The age of the oldest attempt that was never dispatched (A0: {@code PENDING}, {@code authorization_started_at
     * IS NULL}) on the database clock, for {@code flashforge_payment_not_dispatched_oldest_age_seconds} (§6.5.3);
     * 0 if there is none.
     */
    public double oldestNotDispatchedAgeSeconds() {
        return jdbcClient.sql("""
                        SELECT COALESCE(EXTRACT(EPOCH FROM statement_timestamp() - min(created_at)), 0)
                          FROM payment_attempts
                         WHERE status = :pending AND authorization_started_at IS NULL
                        """)
                .param("pending", PaymentAttemptStatus.PENDING.name())
                .query(Double.class)
                .single();
    }

    /** Attempts are never deleted (FK {@code ON DELETE RESTRICT}), so a negative answer stays true. */
    public boolean exists(UUID id) {
        return jdbcClient.sql("SELECT EXISTS (SELECT 1 FROM payment_attempts WHERE id = :id)")
                .param("id", id)
                .query(Boolean.class)
                .single();
    }

    /** @return the status of the order's latest attempt (the only one in the MVP); empty if it has none */
    public Optional<PaymentAttemptStatus> findLatestStatus(UUID orderId) {
        return jdbcClient.sql("""
                        SELECT status
                          FROM payment_attempts
                         WHERE order_id = :orderId
                         ORDER BY attempt_number DESC
                         LIMIT 1
                        """)
                .param("orderId", orderId)
                .query((rs, rowNum) -> PaymentAttemptStatus.valueOf(rs.getString("status")))
                .optional();
    }

    private static List<String> names(Collection<PaymentAttemptStatus> statuses) {
        if (statuses.isEmpty()) {
            throw new IllegalArgumentException("A transition needs at least one source status");
        }
        return statuses.stream().map(PaymentAttemptStatus::name).toList();
    }

    /** What an {@code authorize} for the attempt carries, and the order it belongs to. */
    public record DispatchedAttempt(UUID orderId, BigDecimal amount, String currency) {
    }

    /** An attempt that just became {@code UNKNOWN}. */
    public record UnknownAttempt(UUID orderId, Instant reconcileDeadlineAt) {
    }

    /** An attempt as the reconciliation claim returned it. */
    public record ClaimedAttemptRow(UUID id, BigDecimal amount, String currency, int reconcileAttempts,
            Instant reconcileDeadlineAt, boolean deadlinePassed, String correlationId, String token) {
    }

    /** A stale {@code PENDING} attempt locked by the T6' scan. */
    public record StaleAttemptRow(UUID id, String correlationId) {
    }

    /** The overdue attempts: how many, and the age of the oldest passed deadline in seconds. */
    public record OverdueSummary(long count, double oldestAgeSeconds) {
    }
}
