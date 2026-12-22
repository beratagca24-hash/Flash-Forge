package com.flashforge.reservation.application;

import java.util.UUID;

/**
 * Payload of the {@code ReservationExpired} event, schema version 1 ({@code Architecture.md} §6.9): the released
 * stock and nothing else (no customer data, no price).
 */
record ReservationExpiredPayload(UUID reservationId, UUID productId, int quantity) {
}
