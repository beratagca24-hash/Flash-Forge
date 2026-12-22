package com.flashforge.order.domain;

/**
 * {@code orders.status}. The transitions between these values are defined only in {@code Architecture.md} §6.0
 * (ADR-006); terminal: {@code CONFIRMED}, {@code PAYMENT_FAILED}. There is no cancellation in the MVP.
 */
public enum OrderStatus {
    PENDING_PAYMENT, CONFIRMED, PAYMENT_FAILED
}
