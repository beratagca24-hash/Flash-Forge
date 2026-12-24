package com.flashforge.order.application;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.flashforge.order.domain.OrderStatus;
import com.flashforge.payment.domain.PaymentAttemptStatus;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The response of {@code GET /orders/{id}} ({@code ApiSpecification.md} §4.8): the fields of the creation response
 * ({@link OrderView}), read now, and the order's items. Amounts are strings in the order's currency.
 *
 * @param paymentStatus the current status of the order's payment attempt
 */
public record OrderDetailsView(UUID orderId, String orderNumber, UUID reservationId, OrderStatus status,
        PaymentAttemptStatus paymentStatus, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal totalAmount,
        String currency, List<Item> items) {

    /** {@code unitPrice} is the reservation's price snapshot; {@code lineTotal = unitPrice × quantity}. */
    @Schema(name = "OrderItem")
    public record Item(UUID productId, int quantity,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal unitPrice,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal lineTotal) {
    }
}
