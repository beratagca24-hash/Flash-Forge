package com.flashforge.order.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.flashforge.order.domain.OrderStatus;

/**
 * One row of the customer's own order list ({@code GET /orders}), with the total as a string ({@code "1199.90"}).
 * The items and the payment status are in {@code GET /orders/{id}}.
 */
public record OrderListItemView(UUID orderId, String orderNumber, UUID reservationId, OrderStatus status,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal totalAmount, String currency, Instant createdAt,
        Instant updatedAt) {
}
