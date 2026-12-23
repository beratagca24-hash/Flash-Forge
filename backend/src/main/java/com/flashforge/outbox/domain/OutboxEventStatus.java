package com.flashforge.outbox.domain;

/**
 * {@code outbox_events.status}: the values of its {@code CHECK} constraint (V6). The life cycle is in
 * {@code Architecture.md} §6.8; this type names the values for the Admin event history (OPS-001).
 */
public enum OutboxEventStatus {
    PENDING,
    PROCESSING,
    PROCESSED,
    RETRY_SCHEDULED,
    DEAD_LETTER
}
