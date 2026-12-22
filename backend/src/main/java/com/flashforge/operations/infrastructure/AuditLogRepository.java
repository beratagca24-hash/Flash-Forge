package com.flashforge.operations.infrastructure;

import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** JDBC writes to {@code audit_logs} (ADR-011: JDBC only); joins the caller's transaction. */
@Repository
public class AuditLogRepository {

    private final JdbcClient jdbcClient;

    public AuditLogRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public void insert(UUID actorUserId, String action, String entityType, UUID entityId, String reason,
            String metadataJson, String correlationId) {
        jdbcClient.sql("""
                        INSERT INTO audit_logs (id, actor_user_id, action, entity_type, entity_id, reason, metadata,
                                                correlation_id)
                        VALUES (:id, :actor, :action, :entityType, :entityId, :reason, CAST(:metadata AS jsonb),
                                :correlationId)
                        """)
                .param("id", UUID.randomUUID())
                .param("actor", actorUserId)
                .param("action", action)
                .param("entityType", entityType)
                .param("entityId", entityId)
                .param("reason", reason)
                .param("metadata", metadataJson)
                .param("correlationId", correlationId)
                .update();
    }
}
