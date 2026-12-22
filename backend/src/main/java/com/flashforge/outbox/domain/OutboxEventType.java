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
 *
 * <p>Each type also states whether the catalog names a handler for it (column "İşleyen (MVP)"). Events of a type
 * without one are marked {@code PROCESSED} by the dispatcher directly (§6.8, O-09); events of a type with one are
 * dispatched only once that handler is registered, and wait as {@code PENDING} until then.
 */
public enum OutboxEventType {

    RESERVATION_CREATED("ReservationCreated", AggregateType.RESERVATION, 1, false,
            Set.of("reservationId", "campaignId", "productId", "quantity", "expiresAt")),
    RESERVATION_EXPIRED("ReservationExpired", AggregateType.RESERVATION, 1, false,
            Set.of("reservationId", "productId", "quantity")),
    /** Handled by {@code PaymentInitiationHandler} (PAY-002). */
    ORDER_CREATED("OrderCreated", AggregateType.ORDER, 1, true,
            Set.of("orderId", "reservationId", "paymentAttemptId", "amount", "currency")),
    PAYMENT_SUCCEEDED("PaymentSucceeded", AggregateType.PAYMENT, 1, false,
            Set.of("orderId", "paymentAttemptId")),
    PAYMENT_FAILED("PaymentFailed", AggregateType.PAYMENT, 1, false,
            Set.of("orderId", "paymentAttemptId", "failureCode")),
    PAYMENT_VOIDED("PaymentVoided", AggregateType.PAYMENT, 1, false,
            Set.of("orderId", "paymentAttemptId")),
    PAYMENT_OUTCOME_UNKNOWN("PaymentOutcomeUnknown", AggregateType.PAYMENT, 1, false,
            Set.of("orderId", "paymentAttemptId", "reason", "reconcileDeadlineAt")),
    INVENTORY_ADJUSTED("InventoryAdjusted", AggregateType.INVENTORY, 1, false,
            Set.of("productId", "delta", "reason", "actorUserId"));

    private final String eventName;
    private final AggregateType aggregateType;
    private final int schemaVersion;
    private final boolean handlerRequired;
    private final Set<String> payloadFields;

    OutboxEventType(String eventName, AggregateType aggregateType, int schemaVersion, boolean handlerRequired,
            Set<String> payloadFields) {
        this.eventName = eventName;
        this.aggregateType = aggregateType;
        this.schemaVersion = schemaVersion;
        this.handlerRequired = handlerRequired;
        this.payloadFields = payloadFields;
    }

    /**
     * The type stored as {@code eventName}.
     *
     * @throws IllegalArgumentException if no catalog type has that name
     */
    public static OutboxEventType ofEventName(String eventName) {
        for (OutboxEventType type : values()) {
            if (type.eventName.equals(eventName)) {
                return type;
            }
        }
        throw new IllegalArgumentException("Unknown outbox event type " + eventName);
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

    /**
     * Whether the catalog names a handler for this type. Such an event must never be marked {@code PROCESSED}
     * without its handler.
     */
    public boolean handlerRequired() {
        return handlerRequired;
    }

    /** The exact field names of the payload's JSON object. */
    public Set<String> payloadFields() {
        return payloadFields;
    }
}
