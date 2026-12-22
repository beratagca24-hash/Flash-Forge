package com.flashforge.outbox.application;

import java.util.UUID;

/**
 * The claim no longer owns the event (ADR-010 §2): another claim took it after the lease expired, or the lease
 * expired before a renewal. Thrown inside the handler's transaction, it rolls that transaction back, business
 * effect included; the event's new owner, or the next claim, handles it. The dispatcher counts it in
 * {@code flashforge_worker_lease_lost_total}.
 */
public class OutboxLeaseLostException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public OutboxLeaseLostException(UUID eventId) {
        super("The lease of outbox event " + eventId + " was lost");
    }
}
