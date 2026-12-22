package com.flashforge.outbox.infrastructure;

import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * JDBC access to {@code outbox_events} (ADR-011: JDBC only). Joins the caller's transaction. Only the insert of a
 * new event exists so far; claiming and completing events belong to the dispatcher (OUT-002, OUT-003).
 */
@Repository
public class OutboxEventRepository {

    private final JdbcClient jdbcClient;

    public OutboxEventRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /**
     * Inserts a {@code PENDING} event, due at once on the database clock ({@code next_attempt_at =
     * clock_timestamp()}, ADR-009). {@code attempt_count}, the lease columns and {@code processed_at} keep their
     * initial values (0 and {@code NULL}).
     *
     * @param payloadJson a JSON object
     * @param correlationId the correlation ID of the unit of work, {@code null} if there is none
     */
    public void insertPending(UUID id, String aggregateType, UUID aggregateId, String eventType, int schemaVersion,
            String payloadJson, String correlationId) {
        jdbcClient.sql("""
                        INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, schema_version, payload,
                                                   correlation_id, status, next_attempt_at)
                        VALUES (:id, :aggregateType, :aggregateId, :eventType, :schemaVersion, CAST(:payload AS jsonb),
                                :correlationId, 'PENDING', clock_timestamp())
                        """)
                .param("id", id)
                .param("aggregateType", aggregateType)
                .param("aggregateId", aggregateId)
                .param("eventType", eventType)
                .param("schemaVersion", schemaVersion)
                .param("payload", payloadJson)
                .param("correlationId", correlationId)
                .update();
    }
}
