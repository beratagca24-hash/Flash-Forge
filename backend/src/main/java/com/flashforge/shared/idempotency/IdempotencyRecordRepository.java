package com.flashforge.shared.idempotency;

import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * JDBC access to {@code idempotency_records} (ADR-011: JDBC only). Used by {@link IdempotentCommandExecutor}
 * alone; joins the caller's transaction.
 */
@Repository
class IdempotencyRecordRepository {

    private final JdbcClient jdbcClient;

    IdempotencyRecordRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /**
     * Claims the key with empty response columns ({@code DatabaseDesign.md} §3.10). If another transaction
     * holds an uncommitted claim of the same key, PostgreSQL waits for it to end: after a commit nothing is
     * inserted, after a rollback the row is inserted (READ COMMITTED, ADR-011).
     *
     * @return {@code true} if the row was inserted; {@code false} if a committed record of the key exists
     */
    boolean claim(UUID id, IdempotentRequest request, String requestHash) {
        return jdbcClient.sql("""
                        INSERT INTO idempotency_records (id, scope, principal_id, idempotency_key, request_hash)
                        VALUES (:id, :scope, :principalId, :key, :requestHash)
                        ON CONFLICT (scope, principal_id, idempotency_key) DO NOTHING
                        """)
                .param("id", id)
                .param("scope", request.scope().name())
                .param("principalId", request.principalId())
                .param("key", request.key().value())
                .param("requestHash", requestHash)
                .update() == 1;
    }

    /**
     * The committed record of the key. Under READ COMMITTED this statement takes a new snapshot, so it sees a
     * record whose commit the preceding {@link #claim} waited for.
     */
    Optional<StoredRecord> find(IdempotentRequest request) {
        return jdbcClient.sql("""
                        SELECT request_hash, response_status, response_body::text AS response_body
                          FROM idempotency_records
                         WHERE scope = :scope AND principal_id = :principalId AND idempotency_key = :key
                        """)
                .param("scope", request.scope().name())
                .param("principalId", request.principalId())
                .param("key", request.key().value())
                .query((rs, rowNum) -> new StoredRecord(rs.getString("request_hash"), rs.getInt("response_status"),
                        rs.getString("response_body")))
                .optional();
    }

    /** Fills the response columns of the claimed record; must run before commit (deferred trigger, V5). */
    void complete(UUID id, int responseStatus, String responseBodyJson) {
        int updatedRows = jdbcClient.sql("""
                        UPDATE idempotency_records
                           SET response_status = :status, response_body = CAST(:body AS jsonb)
                         WHERE id = :id
                        """)
                .param("id", id)
                .param("status", responseStatus)
                .param("body", responseBodyJson)
                .update();
        if (updatedRows != 1) {
            throw new IllegalStateException("Completing idempotency record " + id + " updated " + updatedRows + " rows");
        }
    }

    /** A committed record; its response columns are always filled (deferred trigger, V5). */
    record StoredRecord(String requestHash, int responseStatus, String responseBodyJson) {
    }
}
