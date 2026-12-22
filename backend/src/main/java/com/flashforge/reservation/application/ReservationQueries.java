package com.flashforge.reservation.application;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.flashforge.identity.application.CurrentUser;
import com.flashforge.reservation.domain.ReservationNotFoundException;
import com.flashforge.reservation.infrastructure.ReservationRepository;
import com.flashforge.reservation.infrastructure.ReservationRepository.StoredReservation;

/**
 * Reading a reservation (RES-002, {@code ApiSpecification.md} §4.6). No lock is taken.
 */
@Service
public class ReservationQueries {

    private final CurrentUser currentUser;
    private final ReservationRepository reservations;
    private final ReservationOrderLookup orders;

    public ReservationQueries(CurrentUser currentUser, ReservationRepository reservations,
            ReservationOrderLookup orders) {
        this.currentUser = currentUser;
        this.reservations = reservations;
        this.orders = orders;
    }

    /**
     * The logged-in customer's reservation, in the same form as the creation response ({@link ReservationView}):
     * current status, expiry, the item with its price snapshot and the order made from it ({@code null} before
     * T2).
     *
     * <p>The reservation and its order are two reads; a read-only REPEATABLE READ transaction makes them see one
     * snapshot, so a response never mixes the state before T2 with the state after it (an {@code ACTIVE}
     * reservation with an order, or a {@code PAYMENT_PENDING} one without). A read-only snapshot never waits for
     * locks and never fails with a serialization error; commands stay READ COMMITTED (ADR-011).
     *
     * @throws ReservationNotFoundException if the reservation does not exist or belongs to another customer
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReservationView find(UUID reservationId) {
        UUID customerId = currentUser.require().id();
        StoredReservation stored = reservations.findOwned(reservationId, customerId)
                .orElseThrow(() -> new ReservationNotFoundException(reservationId));
        UUID orderId = orders.findOrderId(stored.id()).orElse(null);
        return new ReservationView(stored.id(), stored.campaignId(), stored.status(), stored.expiresAt(), orderId,
                stored.items().stream()
                        .map(item -> new ReservationView.Item(item.productId(), item.quantity(), item.unitPrice(),
                                item.currency()))
                        .toList());
    }
}
