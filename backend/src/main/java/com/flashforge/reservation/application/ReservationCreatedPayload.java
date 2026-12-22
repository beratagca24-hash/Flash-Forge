package com.flashforge.reservation.application;

import java.time.Instant;
import java.util.UUID;

/**
 * Payload of the {@code ReservationCreated} event, schema version 1 ({@code Architecture.md} §6.9). IDs, quantity
 * and expiry only: no customer data and no price.
 */
record ReservationCreatedPayload(UUID reservationId, UUID campaignId, UUID productId, int quantity,
        Instant expiresAt) {
}
