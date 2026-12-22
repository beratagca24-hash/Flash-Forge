package com.flashforge.operations.application;

import java.util.UUID;

import org.slf4j.MDC;
import org.springframework.stereotype.Service;

import com.flashforge.operations.infrastructure.AuditLogRepository;
import com.flashforge.shared.correlation.CorrelationId;
import com.flashforge.shared.transaction.CommandTransaction;

/**
 * Records operations that must stay traceable ({@code DatabaseDesign.md} §3.12). Joins the caller's transaction,
 * so the entry is committed or rolled back together with the operation. Metadata must hold no sensitive data.
 */
@Service
public class AuditLog {

    private final AuditLogRepository repository;

    public AuditLog(AuditLogRepository repository) {
        this.repository = repository;
    }

    /**
     * @param actorUserId {@code null} for the system or a worker
     * @param metadataJson a JSON object, or {@code null}
     */
    @CommandTransaction
    public void record(UUID actorUserId, String action, String entityType, UUID entityId, String reason,
            String metadataJson) {
        repository.insert(actorUserId, action, entityType, entityId, reason, metadataJson,
                MDC.get(CorrelationId.MDC_KEY));
    }
}
