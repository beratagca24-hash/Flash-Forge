package com.flashforge.outbox.api;

import java.util.UUID;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.flashforge.outbox.application.OutboxReplay;
import com.flashforge.outbox.application.OutboxReplay.ReplayedEvent;
import com.flashforge.shared.transaction.TransientDbRetryExecutor;

/**
 * Outbox endpoints of the admin API ({@code ApiSpecification.md} §5). {@code /api/v1/admin/**} requires the
 * {@code ADMIN} role and, for a state change, the CSRF token (SEC-002).
 */
@RestController
@RequestMapping("/api/v1/admin/events")
class AdminOutboxEventController {

    private final OutboxReplay replay;
    private final TransientDbRetryExecutor retryExecutor;

    AdminOutboxEventController(OutboxReplay replay, TransientDbRetryExecutor retryExecutor) {
        this.replay = replay;
        this.retryExecutor = retryExecutor;
    }

    /**
     * Puts a {@code DEAD_LETTER} event back in the queue (OUT-005): {@code 200} with the replayed event;
     * {@code 404 EVENT_NOT_FOUND}, {@code 409 EVENT_NOT_REPLAYABLE} otherwise. No {@code Idempotency-Key}: a second
     * replay is refused, it never runs the event twice.
     */
    @PostMapping("/{eventId}/replay")
    ReplayedEvent replay(@PathVariable UUID eventId) {
        return retryExecutor.call(() -> replay.replay(eventId));
    }
}
