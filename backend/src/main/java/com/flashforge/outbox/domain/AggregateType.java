package com.flashforge.outbox.domain;

/**
 * The aggregate an outbox event belongs to ({@code Architecture.md} §6.9). The names are the values of
 * {@code outbox_events.aggregate_type} and of its {@code CHECK} constraint (V6).
 */
public enum AggregateType {
    RESERVATION,
    ORDER,
    PAYMENT,
    INVENTORY
}
