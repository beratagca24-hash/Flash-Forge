package com.flashforge.order.application;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.flashforge.order.domain.OrderStatus;
import com.flashforge.order.infrastructure.OrderRepository;
import com.flashforge.payment.application.OrderPaymentTransitions;
import com.flashforge.reservation.application.ReservationTransitions;

/**
 * The order module's side of {@link OrderPaymentTransitions} (PAY-002): the order and, through
 * {@link ReservationTransitions}, its reservation and stock, after the payment module's attempt gate changed the
 * attempt. Lock order ({@code Architecture.md} §8): {@code orders} → {@code reservations} →
 * ({@code customer_campaign_quotas}) → {@code inventory}.
 */
@Component
class OrderPaymentOutcomes implements OrderPaymentTransitions {

    private static final List<OrderStatus> SOURCES = List.of(OrderStatus.PENDING_PAYMENT);

    private final OrderRepository orders;
    private final ReservationTransitions reservations;

    OrderPaymentOutcomes(OrderRepository orders, ReservationTransitions reservations) {
        this.orders = orders;
        this.reservations = reservations;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void confirm(UUID orderId) {
        reservations.confirmSale(moveOrder(orderId, OrderStatus.CONFIRMED));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void release(UUID orderId) {
        reservations.releaseAfterPayment(moveOrder(orderId, OrderStatus.PAYMENT_FAILED));
    }

    /** @return the order's reservation */
    private UUID moveOrder(UUID orderId, OrderStatus target) {
        // The attempt gate already changed the attempt: invariant 1 says its order is PENDING_PAYMENT (rule 3).
        return orders.markStatus(orderId, target, SOURCES).orElseThrow(() -> new IllegalStateException("Order "
                + orderId + " is not PENDING_PAYMENT although its payment attempt was: cannot move it to " + target));
    }
}
