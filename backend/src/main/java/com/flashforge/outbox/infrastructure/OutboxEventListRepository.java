package com.flashforge.outbox.infrastructure;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.flashforge.outbox.domain.AggregateType;
import com.flashforge.outbox.domain.OutboxEventStatus;
import com.flashforge.shared.query.SortOrder;
import com.flashforge.shared.query.SqlConditions;
import com.flashforge.shared.query.SqlStatusCounts;

/**
 * The Admin event history ({@code GET /admin/events}, OPS-001): reads {@code outbox_events} without locks and joins
 * the caller's read-only transaction. SQL is built only from the fragments below; values are bound. The lease columns
 * are dispatcher internals and not read.
 */
@Repository
public class OutboxEventListRepository {

    /** API sort field → column: the allowlist of {@code sort}. */
    public static final Map<String, String> SORT_COLUMNS = Map.of(
            "createdAt", "created_at",
            "updatedAt", "updated_at",
            "nextAttemptAt", "next_attempt_at");

    private final JdbcClient jdbcClient;

    public OutboxEventListRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public List<ListedEvent> findPage(Filter filter, SortOrder sort, int limit, long offset) {
        SqlConditions conditions = conditions(filter);
        return jdbcClient.sql("""
                        SELECT id, aggregate_type, aggregate_id, event_type, schema_version, CAST(payload AS text) AS payload,
                               status, attempt_count, next_attempt_at, processed_at, last_error, correlation_id,
                               created_at, updated_at
                          FROM outbox_events""" + conditions.where() + SqlConditions.orderBy(sort, SORT_COLUMNS, "id")
                        + " LIMIT :limit OFFSET :offset")
                .params(conditions.parameters())
                .param("limit", limit)
                .param("offset", offset)
                .query((rs, rowNum) -> new ListedEvent(rs.getObject("id", UUID.class),
                        AggregateType.valueOf(rs.getString("aggregate_type")), rs.getObject("aggregate_id", UUID.class),
                        rs.getString("event_type"), rs.getInt("schema_version"), rs.getString("payload"),
                        OutboxEventStatus.valueOf(rs.getString("status")), rs.getInt("attempt_count"),
                        instant(rs.getObject("next_attempt_at", OffsetDateTime.class)),
                        instant(rs.getObject("processed_at", OffsetDateTime.class)), rs.getString("last_error"),
                        rs.getString("correlation_id"), instant(rs.getObject("created_at", OffsetDateTime.class)),
                        instant(rs.getObject("updated_at", OffsetDateTime.class))))
                .list();
    }

    public long count(Filter filter) {
        SqlConditions conditions = conditions(filter);
        return jdbcClient.sql("SELECT count(*) FROM outbox_events" + conditions.where())
                .params(conditions.parameters())
                .query(Long.class)
                .single();
    }

    /** How many rows are in each status, for the operations summary. */
    public Map<OutboxEventStatus, Long> countByStatus() {
        return SqlStatusCounts.of(jdbcClient, "outbox_events", OutboxEventStatus.class);
    }

    private static SqlConditions conditions(Filter filter) {
        SqlConditions conditions = new SqlConditions();
        if (filter.status() != null) {
            conditions.add("status = :status", "status", filter.status());
        }
        if (filter.eventType() != null) {
            conditions.add("event_type = :eventType", "eventType", filter.eventType());
        }
        if (filter.aggregateType() != null) {
            conditions.add("aggregate_type = :aggregateType", "aggregateType", filter.aggregateType());
        }
        if (filter.aggregateId() != null) {
            conditions.add("aggregate_id = :aggregateId", "aggregateId", filter.aggregateId());
        }
        if (filter.createdFrom() != null) {
            conditions.add("created_at >= :createdFrom", "createdFrom", filter.createdFrom());
        }
        if (filter.createdTo() != null) {
            conditions.add("created_at < :createdTo", "createdTo", filter.createdTo());
        }
        return conditions;
    }

    private static Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    /**
     * Every field may be {@code null}: no condition. {@code eventType} is a catalog event name such as
     * {@code InventoryAdjusted}. {@code createdFrom} is inclusive, {@code createdTo} exclusive.
     */
    public record Filter(OutboxEventStatus status, String eventType, AggregateType aggregateType, UUID aggregateId,
            Instant createdFrom, Instant createdTo) {
    }

    /** An event as stored, without its lease; {@code payloadJson} is the payload's JSON object. */
    public record ListedEvent(UUID id, AggregateType aggregateType, UUID aggregateId, String eventType,
            int schemaVersion, String payloadJson, OutboxEventStatus status, int attemptCount, Instant nextAttemptAt,
            Instant processedAt, String lastError, String correlationId, Instant createdAt, Instant updatedAt) {
    }
}
