package com.flashforge.order.application;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.flashforge.order.infrastructure.OrderRepository;
import com.flashforge.reservation.application.ReservationOrderLookup;

/** The order module's side of {@link ReservationOrderLookup}: the reservation read shows its order's ID. */
@Component
class OrderIdsByReservation implements ReservationOrderLookup {

    private final OrderRepository orders;

    OrderIdsByReservation(OrderRepository orders) {
        this.orders = orders;
    }

    /** Joins the caller's transaction, if any; the order table is read without a lock. */
    @Override
    public Optional<UUID> findOrderId(UUID reservationId) {
        return orders.findIdByReservation(reservationId);
    }
}
