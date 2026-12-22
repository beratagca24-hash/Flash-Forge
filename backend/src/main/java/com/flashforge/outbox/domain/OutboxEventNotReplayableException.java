package com.flashforge.outbox.domain;

import java.util.UUID;

import com.flashforge.shared.error.BusinessException;
import com.flashforge.shared.error.ErrorCode;

/**
 * Only a {@code DEAD_LETTER} event can be replayed ({@code Architecture.md} §6.8, {@code ApiSpecification.md} §5:
 * {@code 409 EVENT_NOT_REPLAYABLE}); every other event is still on its way or done.
 */
public final class OutboxEventNotReplayableException extends BusinessException {

    public OutboxEventNotReplayableException(UUID eventId, String status) {
        super(ErrorCode.EVENT_NOT_REPLAYABLE, "Event " + eventId + " is " + status + "; only a DEAD_LETTER event can"
                + " be replayed.");
    }
}
