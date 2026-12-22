package com.flashforge.outbox.application;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.flashforge.identity.application.CurrentUser;
import com.flashforge.operations.application.AuditLog;
import com.flashforge.outbox.domain.OutboxEventNotFoundException;
import com.flashforge.outbox.domain.OutboxEventNotReplayableException;
import com.flashforge.outbox.infrastructure.OutboxEventRepository;
import com.flashforge.outbox.infrastructure.OutboxEventRepository.LockedEventRow;
import com.flashforge.shared.transaction.CommandTransaction;

import tools.jackson.databind.json.JsonMapper;

/**
 * Admin replay of a dead-lettered outbox event (OUT-005, {@code Architecture.md} §6.8, {@code ApiSpecification.md}
 * §5): the event goes back to {@code PENDING} with {@code attempt_count = 0}, due at once, and the dispatcher handles
 * it again like a new event. Only a {@code DEAD_LETTER} event can be replayed; a replay of any other event, a
 * second replay included, changes nothing ({@code 409 EVENT_NOT_REPLAYABLE}). Replaying is safe because every
 * handler is idempotent on its business key (§6.9): e.g. an {@code OrderCreated} whose attempt is no longer
 * {@code PENDING} is completed without a second {@code authorize}.
 *
 * <p>The replay and its {@code OUTBOX_EVENT_REPLAYED} audit entry (actor, the event's type, its previous attempt
 * count and last error) are written in one transaction. The previous {@code last_error} is cleared on the event, so
 * an error shown after the replay always belongs to an attempt made after it; the audit entry keeps it. The text is
 * already free of secrets ({@code OutboxErrors}).
 */
@Service
public class OutboxReplay {

    static final String AUDIT_ACTION = "OUTBOX_EVENT_REPLAYED";
    static final String AUDIT_ENTITY_TYPE = "OUTBOX_EVENT";

    private static final Logger log = LoggerFactory.getLogger(OutboxReplay.class);

    private final OutboxEventRepository events;
    private final AuditLog auditLog;
    private final CurrentUser currentUser;
    private final JsonMapper jsonMapper;

    public OutboxReplay(OutboxEventRepository events, AuditLog auditLog, CurrentUser currentUser,
            JsonMapper jsonMapper) {
        this.events = events;
        this.auditLog = auditLog;
        this.currentUser = currentUser;
        this.jsonMapper = jsonMapper;
    }

    /**
     * Replays the event for the logged-in Admin.
     *
     * @throws OutboxEventNotFoundException if there is no such event
     * @throws OutboxEventNotReplayableException if the event is not {@code DEAD_LETTER}
     */
    @CommandTransaction
    public ReplayedEvent replay(UUID eventId) {
        UUID actorId = currentUser.require().id();
        LockedEventRow event = events.lockForAdmin(eventId).orElseThrow(() -> new OutboxEventNotFoundException(eventId));
        Instant nextAttemptAt = events.replayDeadLetter(eventId)
                .orElseThrow(() -> new OutboxEventNotReplayableException(eventId, event.status()));
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("eventType", event.eventType());
        metadata.put("previousAttemptCount", event.attemptCount());
        metadata.put("previousLastError", event.lastError());
        auditLog.record(actorId, AUDIT_ACTION, AUDIT_ENTITY_TYPE, eventId, null,
                jsonMapper.writeValueAsString(metadata));
        log.warn("Outbox event {} ({}) replayed by Admin {} after {} attempts", eventId, event.eventType(), actorId,
                event.attemptCount());
        return new ReplayedEvent(eventId, event.eventType(), "PENDING", 0, nextAttemptAt);
    }

    /** The replayed event: {@code PENDING}, no attempts yet, due at {@code nextAttemptAt}. */
    public record ReplayedEvent(UUID eventId, String eventType, String status, int attemptCount,
            Instant nextAttemptAt) {
    }
}
