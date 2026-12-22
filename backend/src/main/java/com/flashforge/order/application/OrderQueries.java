package com.flashforge.order.application;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.flashforge.identity.application.CurrentUser;
import com.flashforge.order.domain.OrderNotFoundException;
import com.flashforge.order.infrastructure.OrderRepository;
import com.flashforge.order.infrastructure.OrderRepository.StoredOrder;
import com.flashforge.payment.application.PaymentAttempts;
import com.flashforge.payment.domain.PaymentAttemptStatus;

/**
 * Reading an order (ORD-002, {@code ApiSpecification.md} §4.8). No lock is taken.
 */
@Service
public class OrderQueries {

    private final CurrentUser currentUser;
    private final OrderRepository orders;
    private final PaymentAttempts paymentAttempts;

    public OrderQueries(CurrentUser currentUser, OrderRepository orders, PaymentAttempts paymentAttempts) {
        this.currentUser = currentUser;
        this.orders = orders;
        this.paymentAttempts = paymentAttempts;
    }

    /**
     * The logged-in customer's order with its items and the current status of its payment attempt
     * ({@code paymentStatus}, {@code VOIDED} included).
     *
     * <p>The order and its attempt are two reads in two modules; a read-only REPEATABLE READ transaction makes
     * them see one snapshot, so the response never mixes the state before a payment transition with the state
     * after it (e.g. {@code CONFIRMED} with a {@code PENDING} payment). A read-only snapshot never waits for locks
     * and never fails with a serialization error; commands stay READ COMMITTED (ADR-011).
     *
     * @throws OrderNotFoundException if the order does not exist or belongs to another customer
     * @throws IllegalStateException if the order has no payment attempt (every T2 creates one)
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OrderDetailsView find(UUID orderId) {
        UUID customerId = currentUser.require().id();
        StoredOrder stored = orders.findOwned(orderId, customerId)
                .orElseThrow(() -> new OrderNotFoundException(orderId));
        PaymentAttemptStatus paymentStatus = paymentAttempts.currentStatus(stored.id())
                .orElseThrow(() -> new IllegalStateException("Order " + stored.id() + " has no payment attempt"));
        return new OrderDetailsView(stored.id(), stored.orderNumber(), stored.reservationId(), stored.status(),
                paymentStatus, stored.totalAmount(), stored.currency(),
                stored.items().stream()
                        .map(item -> new OrderDetailsView.Item(item.productId(), item.quantity(), item.unitPrice(),
                                item.lineTotal()))
                        .toList());
    }
}
