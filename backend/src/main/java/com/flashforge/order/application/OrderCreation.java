package com.flashforge.order.application;

import java.math.BigDecimal;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.flashforge.identity.application.CurrentUser;
import com.flashforge.order.domain.OrderStatus;
import com.flashforge.order.infrastructure.OrderRepository;
import com.flashforge.outbox.application.OutboxWriter;
import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.payment.application.PaymentAttempts;
import com.flashforge.payment.domain.PaymentAttemptStatus;
import com.flashforge.reservation.application.ReservationTransitions;
import com.flashforge.reservation.application.ReservedItem;
import com.flashforge.shared.error.InvalidRequestException;
import com.flashforge.shared.idempotency.IdempotencyKey;
import com.flashforge.shared.idempotency.IdempotencyScope;
import com.flashforge.shared.idempotency.IdempotentCommandExecutor;
import com.flashforge.shared.idempotency.IdempotentRequest;
import com.flashforge.shared.idempotency.IdempotentResult;

/**
 * Creating an order from a reservation: transition T2 of {@code Architecture.md} §6.0 (ORD-001, §6.2).
 *
 * <p>One READ COMMITTED transaction, opened by {@link IdempotentCommandExecutor} (ADR-007), in this order:
 * idempotency claim → reservation {@code FOR UPDATE} with the ownership condition → conditional
 * {@code ACTIVE → PAYMENT_PENDING} on the database clock → order, item and {@code PENDING} payment attempt →
 * {@code OrderCreated} outbox event → idempotency response. Existing rows are locked in the order of
 * {@code Architecture.md} §8: {@code idempotency_records} → {@code reservations}; the order, item, attempt and
 * event are new rows. Any failure rolls everything back, the claim included.
 *
 * <p>No payment happens here (§4.7 rule 5): the attempt stays {@code PENDING} until the {@code OrderCreated}
 * handler (PAY-002) sends it. The stock stays reserved; T2 does not touch inventory. The campaign is not checked:
 * an {@code ACTIVE} reservation can be ordered within its TTL even after the campaign ended (§6.11).
 *
 * <p>Call it outside a transaction, through {@link com.flashforge.shared.transaction.TransientDbRetryExecutor}.
 */
@Service
public class OrderCreation {

    private final IdempotentCommandExecutor idempotentCommands;
    private final CurrentUser currentUser;
    private final ReservationTransitions reservationTransitions;
    private final OrderRepository orders;
    private final PaymentAttempts paymentAttempts;
    private final OutboxWriter outbox;

    public OrderCreation(IdempotentCommandExecutor idempotentCommands, CurrentUser currentUser,
            ReservationTransitions reservationTransitions, OrderRepository orders, PaymentAttempts paymentAttempts,
            OutboxWriter outbox) {
        this.idempotentCommands = idempotentCommands;
        this.currentUser = currentUser;
        this.reservationTransitions = reservationTransitions;
        this.orders = orders;
        this.paymentAttempts = paymentAttempts;
        this.outbox = outbox;
    }

    /**
     * The customer is the logged-in user; the reservation must be theirs.
     *
     * @return the new order ({@code 201}), or the stored response of an earlier request with the same key
     * @throws InvalidRequestException if {@code reservationId} is missing; checked before the idempotency claim
     * @throws com.flashforge.shared.error.BusinessException for a failed guard, in the order of
     *     {@code ApiSpecification.md} §4.7, or a reused key
     */
    public IdempotentResult<OrderView> create(IdempotencyKey key, UUID reservationId) {
        if (reservationId == null) {
            throw new InvalidRequestException("reservationId is required");
        }
        UUID customerId = currentUser.require().id();
        IdempotentRequest command = new IdempotentRequest(IdempotencyScope.CREATE_ORDER, customerId, key,
                canonicalForm(reservationId));
        return idempotentCommands.execute(command, HttpStatus.CREATED, OrderView.class,
                () -> placeOrder(customerId, reservationId));
    }

    /** Runs inside the executor's transaction, after the claim. */
    private OrderView placeOrder(UUID customerId, UUID reservationId) {
        ReservedItem item = reservationTransitions.startPayment(reservationId, customerId);

        // The amount comes from the reservation's price snapshot (§4.7 rule 4). NUMERIC(12,2) × quantity is exact.
        BigDecimal lineTotal = item.unitPrice().multiply(BigDecimal.valueOf(item.quantity()));
        BigDecimal totalAmount = lineTotal;
        String currency = item.currency();

        UUID orderId = UUID.randomUUID();
        String orderNumber = orders.insertPendingPayment(orderId, reservationId, customerId, totalAmount, currency);
        orders.insertItem(UUID.randomUUID(), orderId, item.productId(), item.quantity(), item.unitPrice(), lineTotal);
        UUID paymentAttemptId = paymentAttempts.createPending(orderId, totalAmount, currency);
        outbox.append(OutboxEventType.ORDER_CREATED, orderId,
                new OrderCreatedPayload(orderId, reservationId, paymentAttemptId, totalAmount, currency));

        return new OrderView(orderId, orderNumber, reservationId, OrderStatus.PENDING_PAYMENT,
                PaymentAttemptStatus.PENDING, totalAmount, currency);
    }

    /**
     * The request content in a fixed form, for the idempotency hash (ADR-007): field order, whitespace and ignored
     * fields of the original body do not change it.
     */
    static String canonicalForm(UUID reservationId) {
        return "{\"reservationId\":\"" + reservationId + "\"}";
    }
}
