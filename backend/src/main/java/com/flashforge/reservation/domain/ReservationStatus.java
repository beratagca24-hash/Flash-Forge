package com.flashforge.reservation.domain;

/**
 * {@code reservations.status}. The transitions between these values are defined only in
 * {@code Architecture.md} §6.0 (ADR-006); terminal: {@code CONFIRMED}, {@code EXPIRED}, {@code RELEASED}.
 */
public enum ReservationStatus {
    ACTIVE, PAYMENT_PENDING, CONFIRMED, EXPIRED, RELEASED
}
