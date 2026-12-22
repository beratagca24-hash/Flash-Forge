package com.flashforge.reservation.application;

import java.util.Optional;
import java.util.UUID;

/**
 * Finds the order made from a reservation, for the {@code orderId} of {@code GET /reservations/{id}}
 * ({@code ApiSpecification.md} §4.6). The order module implements it: the order module depends on this module
 * (transition T2), so this module asks through its own interface instead of depending on the order module.
 */
public interface ReservationOrderLookup {

    /** @return the ID of the order made from the reservation; empty if there is none */
    Optional<UUID> findOrderId(UUID reservationId);
}
