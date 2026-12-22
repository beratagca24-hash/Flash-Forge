package com.flashforge.order.application;

import java.math.BigDecimal;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.flashforge.order.domain.OrderStatus;
import com.flashforge.payment.domain.PaymentAttemptStatus;

/**
 * The response of {@code POST /orders} ({@code ApiSpecification.md} §4.7). It is also the body stored with the
 * idempotency record and replayed unchanged, so its JSON form is the API contract.
 *
 * @param status the order status when the response was made; a replayed response keeps {@code PENDING_PAYMENT}
 * @param paymentStatus the payment attempt's status when the response was made; {@code GET /orders/{id}} shows
 *     the current one
 * @param totalAmount the sum of the line totals, from the reservation's price snapshot, as a string
 *     ({@code "1199.90"})
 */
public record OrderView(UUID orderId, String orderNumber, UUID reservationId, OrderStatus status,
        PaymentAttemptStatus paymentStatus, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal totalAmount,
        String currency) {
}
