package com.flashforge.reservation.application;

import java.util.UUID;

import org.springframework.stereotype.Service;

import com.flashforge.identity.application.CurrentUser;
import com.flashforge.reservation.domain.ReservationNotFoundException;
import com.flashforge.reservation.infrastructure.ReservationRepository;
import com.flashforge.reservation.infrastructure.ReservationRepository.StoredReservation;

/**
 * Reading a reservation (RES-002, {@code ApiSpecification.md} §4.6). One statement, no lock and no
 * transaction of its own.
 */
@Service
public class ReservationQueries {

    private final CurrentUser currentUser;
    private final ReservationRepository reservations;

    public ReservationQueries(CurrentUser currentUser, ReservationRepository reservations) {
        this.currentUser = currentUser;
        this.reservations = reservations;
    }

    /**
     * The logged-in customer's reservation, in the same form as the creation response ({@link ReservationView}):
     * current status, expiry and the item with its price snapshot.
     *
     * <p>{@code orderId} is always {@code null} in Phase 2: there are no orders yet. The order module (ORD-001,
     * ORD-002) fills it from the order made from the reservation.
     *
     * @throws ReservationNotFoundException if the reservation does not exist or belongs to another customer
     */
    public ReservationView find(UUID reservationId) {
        UUID customerId = currentUser.require().id();
        StoredReservation stored = reservations.findOwned(reservationId, customerId)
                .orElseThrow(() -> new ReservationNotFoundException(reservationId));
        return new ReservationView(stored.id(), stored.campaignId(), stored.status(), stored.expiresAt(), null,
                stored.items().stream()
                        .map(item -> new ReservationView.Item(item.productId(), item.quantity(), item.unitPrice(),
                                item.currency()))
                        .toList());
    }
}
