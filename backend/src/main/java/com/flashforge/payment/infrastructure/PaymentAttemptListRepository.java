package com.flashforge.payment.infrastructure;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.flashforge.payment.domain.PaymentAttemptStatus;
import com.flashforge.shared.query.SortOrder;
import com.flashforge.shared.query.SqlConditions;
import com.flashforge.shared.query.SqlStatusCounts;

/**
 * The Admin payment attempt list ({@code GET /admin/payments}, OPS-001): reads {@code payment_attempts} without locks
 * and joins the caller's read-only transaction. SQL is built only from the fragments below; values are bound. The
 * lease columns ({@code locked_by}, {@code locked_at}, {@code locked_until}) are worker internals and not read.
 *
 * <p>The {@code overdue} filter (OPS-005, {@code Architecture.md} §6.10: {@code status = 'UNKNOWN' AND
 * reconcile_deadline_at < clock_timestamp()}) compares with one instant of the database clock that the caller read
 * at the start of its transaction, so the page and the total count agree on which attempts are overdue.
 */
@Repository
public class PaymentAttemptListRepository {

    /** API sort field → column: the allowlist of {@code sort}. */
    public static final Map<String, String> SORT_COLUMNS = Map.of(
            "createdAt", "created_at",
            "updatedAt", "updated_at");

    private final JdbcClient jdbcClient;

    public PaymentAttemptListRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public List<ListedAttempt> findPage(Filter filter, SortOrder sort, int limit, long offset) {
        SqlConditions conditions = conditions(filter);
        return jdbcClient.sql("""
                        SELECT id, order_id, attempt_number, provider, status, amount, currency, failure_code,
                               authorization_started_at, authorize_request_count, reconcile_attempts,
                               next_reconcile_at, reconcile_deadline_at, last_reconcile_error, created_at, updated_at
                          FROM payment_attempts""" + conditions.where()
                        + SqlConditions.orderBy(sort, SORT_COLUMNS, "id") + " LIMIT :limit OFFSET :offset")
                .params(conditions.parameters())
                .param("limit", limit)
                .param("offset", offset)
                .query((rs, rowNum) -> new ListedAttempt(rs.getObject("id", UUID.class),
                        rs.getObject("order_id", UUID.class), rs.getInt("attempt_number"), rs.getString("provider"),
                        PaymentAttemptStatus.valueOf(rs.getString("status")), rs.getBigDecimal("amount"),
                        rs.getString("currency"), rs.getString("failure_code"),
                        instant(rs.getObject("authorization_started_at", OffsetDateTime.class)),
                        rs.getInt("authorize_request_count"), rs.getInt("reconcile_attempts"),
                        instant(rs.getObject("next_reconcile_at", OffsetDateTime.class)),
                        instant(rs.getObject("reconcile_deadline_at", OffsetDateTime.class)),
                        rs.getString("last_reconcile_error"),
                        instant(rs.getObject("created_at", OffsetDateTime.class)),
                        instant(rs.getObject("updated_at", OffsetDateTime.class))))
                .list();
    }

    public long count(Filter filter) {
        SqlConditions conditions = conditions(filter);
        return jdbcClient.sql("SELECT count(*) FROM payment_attempts" + conditions.where())
                .params(conditions.parameters())
                .query(Long.class)
                .single();
    }

    /** How many rows are in each status, for the operations summary. */
    public Map<PaymentAttemptStatus, Long> countByStatus() {
        return SqlStatusCounts.of(jdbcClient, "payment_attempts", PaymentAttemptStatus.class);
    }

    private static SqlConditions conditions(Filter filter) {
        SqlConditions conditions = new SqlConditions();
        if (filter.status() != null) {
            conditions.add("status = :status", "status", filter.status());
        }
        if (filter.orderId() != null) {
            conditions.add("order_id = :orderId", "orderId", filter.orderId());
        }
        if (filter.createdFrom() != null) {
            conditions.add("created_at >= :createdFrom", "createdFrom", filter.createdFrom());
        }
        if (filter.createdTo() != null) {
            conditions.add("created_at < :createdTo", "createdTo", filter.createdTo());
        }
        if (filter.overdueAt() != null) {
            conditions.add("status = 'UNKNOWN' AND reconcile_deadline_at < :overdueAt", "overdueAt",
                    filter.overdueAt());
        }
        return conditions;
    }

    private static Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    /**
     * Every field may be {@code null}: no condition. {@code createdFrom} is inclusive, {@code createdTo} exclusive.
     *
     * @param overdueAt only overdue attempts: {@code UNKNOWN} with {@code reconcile_deadline_at} strictly before this
     *     instant of the database clock
     */
    public record Filter(PaymentAttemptStatus status, UUID orderId, Instant createdFrom, Instant createdTo,
            Instant overdueAt) {
    }

    /** A payment attempt as stored, without its lease. Nullable columns are {@code null} here too. */
    public record ListedAttempt(UUID id, UUID orderId, int attemptNumber, String provider, PaymentAttemptStatus status,
            BigDecimal amount, String currency, String failureCode, Instant authorizationStartedAt,
            int authorizeRequestCount, int reconcileAttempts, Instant nextReconcileAt, Instant reconcileDeadlineAt,
            String lastReconcileError, Instant createdAt, Instant updatedAt) {
    }
}
