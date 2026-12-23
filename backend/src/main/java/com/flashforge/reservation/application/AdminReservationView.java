package com.flashforge.reservation.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.flashforge.reservation.domain.ReservationStatus;

/**
 * One row of the Admin reservation list ({@code GET /admin/reservations}, OPS-001): the reservation and its single
 * item (MVP), with the price snapshot as a string ({@code "1199.90"}).
 */
public record AdminReservationView(UUID reservationId, UUID customerId, UUID campaignId, ReservationStatus status,
        Instant expiresAt, UUID productId, int quantity,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal unitPrice, String currency, Instant createdAt,
        Instant updatedAt) {
}
