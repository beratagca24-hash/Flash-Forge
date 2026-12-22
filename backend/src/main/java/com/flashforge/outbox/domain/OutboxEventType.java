package com.flashforge.outbox.domain;

import java.util.Set;

/**
 * The event catalog of {@code Architecture.md} §6.9 in code. A type outside this list cannot be written; the same
 * list is the {@code CHECK} constraint of {@code outbox_events.event_type} (V6). A new event type is added to the
 * document first, then here and to the constraint (a new migration).
 *
 * <p>Each type fixes its aggregate type, the schema version of its payload and the payload's field names. The
 * payload of an event has exactly these fields, none {@code null}, so an event cannot carry anything else
 * (personal data, secrets or payment data, §6.9). Changing the fields of a type means a new schema version.
 */
public enum OutboxEventType {

    RESERVATION_CREATED("ReservationCreated", AggregateType.RESERVATION, 1,
            Set.of("reservationId", "campaignId", "productId", "quantity", "expiresAt")),
    RESERVATION_EXPIRED("ReservationExpired", AggregateType.RESERVATION, 1,
            Set.of("reservationId", "productId", "quantity")),
    ORDER_CREATED("OrderCreated", AggregateType.ORDER, 1,
            Set.of("orderId", "reservationId", "paymentAttemptId", "amount", "currency")),
    PAYMENT_SUCCEEDED("PaymentSucceeded", AggregateType.PAYMENT, 1,
            Set.of("orderId", "paymentAttemptId")),
    PAYMENT_FAILED("PaymentFailed", AggregateType.PAYMENT, 1,
            Set.of("orderId", "paymentAttemptId", "failureCode")),
    PAYMENT_VOIDED("PaymentVoided", AggregateType.PAYMENT, 1,
            Set.of("orderId", "paymentAttemptId")),
    PAYMENT_OUTCOME_UNKNOWN("PaymentOutcomeUnknown", AggregateType.PAYMENT, 1,
            Set.of("orderId", "paymentAttemptId", "reason", "reconcileDeadlineAt")),
    INVENTORY_ADJUSTED("InventoryAdjusted", AggregateType.INVENTORY, 1,
            Set.of("productId", "delta", "reason", "actorUserId"));

    private final String eventName;
    private final AggregateType aggregateType;
    private final int schemaVersion;
    private final Set<String> payloadFields;

    OutboxEventType(String eventName, AggregateType aggregateType, int schemaVersion, Set<String> payloadFields) {
        this.eventName = eventName;
        this.aggregateType = aggregateType;
        this.schemaVersion = schemaVersion;
        this.payloadFields = payloadFields;
    }

    /** The value stored in {@code outbox_events.event_type}, e.g. {@code ReservationCreated}. */
    public String eventName() {
        return eventName;
    }

    public AggregateType aggregateType() {
        return aggregateType;
    }

    /** The version written with every new event of this type ({@code outbox_events.schema_version}). */
    public int schemaVersion() {
        return schemaVersion;
    }

    /** The exact field names of the payload's JSON object. */
    public Set<String> payloadFields() {
        return payloadFields;
    }
}
