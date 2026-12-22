package com.flashforge.payment.infrastructure;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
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
     * Transition T6 ({@code Architecture.md} §6.0): {@code PENDING} → {@code UNKNOWN} with the reconciliation
     * schedule, both relative to the database clock: {@code reconcile_deadline_at = clock + deadline},
     * {@code next_reconcile_at = clock + firstCheckDelay}.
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
                         WHERE id = :id AND status IN (:sources)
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
}
