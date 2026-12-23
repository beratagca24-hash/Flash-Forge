package com.flashforge.outbox.application;

import java.time.Instant;
import java.util.UUID;

import com.flashforge.outbox.domain.AggregateType;
import com.flashforge.outbox.domain.OutboxEventStatus;

import tools.jackson.databind.JsonNode;

/**
 * One row of the Admin event history ({@code GET /admin/events}, OPS-001). The payload is shown as stored: by the
 * catalog's rules it holds exactly the catalog's fields and no personal data, secret or payment data
 * ({@code Architecture.md} §6.9). {@code lastError} is already free of secrets ({@code OutboxErrors}).
 */
public record AdminEventView(UUID eventId, AggregateType aggregateType, UUID aggregateId, String eventType,
        int schemaVersion, JsonNode payload, OutboxEventStatus status, int attemptCount, Instant nextAttemptAt,
        Instant processedAt, String lastError, String correlationId, Instant createdAt, Instant updatedAt) {
}
