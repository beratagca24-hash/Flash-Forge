package com.flashforge.reservation.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.flashforge.reservation.domain.ReservationStatus;

/**
 * A reservation as the API returns it ({@code ApiSpecification.md} §4.5). This is also the body stored with
 * the idempotency record and replayed unchanged, so its JSON form is the API contract.
 *
 * @param orderId the order made from the reservation; always {@code null} at creation
 */
public record ReservationView(UUID reservationId, UUID campaignId, ReservationStatus status, Instant expiresAt,
        UUID orderId, List<Item> items) {

    /** {@code unitPrice} is the campaign sale price at reservation time, as a string ({@code "1199.90"}). */
    public record Item(UUID productId, int quantity, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal unitPrice,
            String currency) {
    }
}
