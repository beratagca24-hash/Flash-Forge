package com.flashforge.order.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.flashforge.order.domain.OrderStatus;

/**
 * One row of the Admin order list ({@code GET /admin/orders}, OPS-001), with the total as a string
 * ({@code "1199.90"}). The payment status is in the payment list ({@code GET /admin/payments?orderId=...}).
 */
public record AdminOrderView(UUID orderId, String orderNumber, UUID reservationId, UUID customerId,
        OrderStatus status, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal totalAmount, String currency,
        Instant createdAt, Instant updatedAt) {
}
