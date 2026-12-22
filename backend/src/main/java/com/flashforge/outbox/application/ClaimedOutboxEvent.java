package com.flashforge.outbox.application;

import java.util.Objects;
import java.util.UUID;

import com.flashforge.outbox.domain.OutboxEventType;

/**
 * An outbox event as one claim of the dispatcher leased it (OUT-002): the stored event plus this claim's lease
 * token and attempt number. A handler receives it and passes it back to {@link OutboxEventCompletion}, whose writes
 * are guarded by the token.
 *
 * <p>The object belongs to one dispatch on one thread. It also records whether the handler's completing
 * transaction has committed, so that the dispatcher can tell a handler that returned without completing the event.
 */
public final class ClaimedOutboxEvent {

    private final UUID id;
    private final OutboxEventType type;
    private final UUID aggregateId;
    private final int schemaVersion;
    private final String payload;
    private final String correlationId;
    private final int attemptCount;
    private final String leaseToken;

    private volatile boolean completed;

    /**
     * @param payload the payload as a JSON object (catalog fields of {@code type}, Architecture.md §6.9)
     * @param correlationId the stored correlation ID, {@code null} if the event has none
     * @param attemptCount the attempt this claim is, counting from 1 ({@code attempt_count} after the claim)
     */
    public ClaimedOutboxEvent(UUID id, OutboxEventType type, UUID aggregateId, int schemaVersion, String payload,
            String correlationId, int attemptCount, String leaseToken) {
        this.id = Objects.requireNonNull(id, "id");
        this.type = Objects.requireNonNull(type, "type");
        this.aggregateId = Objects.requireNonNull(aggregateId, "aggregateId");
        this.schemaVersion = schemaVersion;
        this.payload = Objects.requireNonNull(payload, "payload");
        this.correlationId = correlationId;
        this.attemptCount = attemptCount;
        this.leaseToken = Objects.requireNonNull(leaseToken, "leaseToken");
    }

    public UUID id() {
        return id;
    }

    public OutboxEventType type() {
        return type;
    }

    public UUID aggregateId() {
        return aggregateId;
    }

    public int schemaVersion() {
        return schemaVersion;
    }

    /** The payload as JSON text. */
    public String payload() {
        return payload;
    }

    /** The correlation ID stored with the event; {@code null} if it has none. */
    public String correlationId() {
        return correlationId;
    }

    /** Which attempt this claim is, from 1. */
    public int attemptCount() {
        return attemptCount;
    }

    /** This claim's lease (fencing) token, {@code <instanceId>:<uuid>}. */
    public String leaseToken() {
        return leaseToken;
    }

    /** Whether a transaction that marked this event {@code PROCESSED} under this claim has committed. */
    boolean isCompleted() {
        return completed;
    }

    void markCompleted() {
        completed = true;
    }

    @Override
    public String toString() {
        return type.eventName() + " " + id + " (attempt " + attemptCount + ")";
    }
}
