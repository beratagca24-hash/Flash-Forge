package com.flashforge.outbox.application;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.outbox.infrastructure.OutboxEventRepository;
import com.flashforge.shared.correlation.CorrelationId;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Records an event in the transactional outbox (ADR-005, OUT-001): the row is inserted in the transaction of the
 * state change that produces it ({@code Architecture.md} §6.0, Outbox column), so the change and its event are
 * committed or rolled back together. There is no other way to write {@code outbox_events}.
 *
 * <p>The writer never opens a transaction of its own: called without one it fails
 * ({@link Propagation#MANDATORY}) instead of committing an event on its own. The event is {@code PENDING} and due
 * at once; it is processed by the dispatcher (OUT-002, OUT-003). Until then it stays {@code PENDING} (O-18).
 *
 * <p>In the lock order of {@code Architecture.md} §8 the event is a new row: it is written after the business
 * rows, and waits for no other transaction.
 */
@Service
public class OutboxWriter {

    private final OutboxEventRepository repository;
    private final JsonMapper jsonMapper;

    public OutboxWriter(OutboxEventRepository repository, JsonMapper jsonMapper) {
        this.repository = repository;
        this.jsonMapper = jsonMapper;
    }

    /**
     * Writes a {@code PENDING} event of {@code type} for the aggregate {@code aggregateId} in the caller's
     * transaction. The aggregate type and schema version come from the catalog; the correlation ID comes from
     * the MDC ({@link CorrelationId#MDC_KEY}) and is {@code null} if none is set.
     *
     * @param payload serialized to JSON; it must be a JSON object with exactly the catalog's fields for
     *     {@code type} ({@link OutboxEventType#payloadFields()}), none of them {@code null}
     * @return the new event's ID
     * @throws org.springframework.transaction.IllegalTransactionStateException if no transaction is active
     * @throws IllegalArgumentException if the payload does not match the catalog; nothing is written
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID append(OutboxEventType type, UUID aggregateId, Object payload) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(payload, "payload");
        JsonNode json = jsonMapper.valueToTree(payload);
        requireCatalogPayload(type, json);

        UUID id = UUID.randomUUID();
        repository.insertPending(id, type.aggregateType().name(), aggregateId, type.eventName(), type.schemaVersion(),
                jsonMapper.writeValueAsString(json), MDC.get(CorrelationId.MDC_KEY));
        return id;
    }

    private static void requireCatalogPayload(OutboxEventType type, JsonNode json) {
        if (!json.isObject()) {
            throw new IllegalArgumentException(type.eventName() + " payload must be a JSON object");
        }
        Set<String> fields = new TreeSet<>(json.propertyNames());
        if (!fields.equals(type.payloadFields())) {
            throw new IllegalArgumentException(type.eventName() + " payload fields " + fields
                    + " differ from the catalog " + new TreeSet<>(type.payloadFields()));
        }
        for (Map.Entry<String, JsonNode> field : json.properties()) {
            if (field.getValue().isNull()) {
                throw new IllegalArgumentException(type.eventName() + " payload field " + field.getKey() + " is null");
            }
        }
    }
}
