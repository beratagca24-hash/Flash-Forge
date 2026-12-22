package com.flashforge.outbox.domain;

import java.util.UUID;

import com.flashforge.shared.error.BusinessException;
import com.flashforge.shared.error.ErrorCode;

/** No outbox event has this ID ({@code ApiSpecification.md} §7: {@code 404 EVENT_NOT_FOUND}). */
public final class OutboxEventNotFoundException extends BusinessException {

    public OutboxEventNotFoundException(UUID eventId) {
        super(ErrorCode.EVENT_NOT_FOUND, "Event " + eventId + " was not found.");
    }
}
