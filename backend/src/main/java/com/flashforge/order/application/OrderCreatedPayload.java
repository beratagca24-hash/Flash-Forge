package com.flashforge.order.application;

import java.math.BigDecimal;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;

/**
 * Payload of the {@code OrderCreated} event, schema version 1 ({@code Architecture.md} §6.9): what the payment
 * handler (PAY-002) needs to authorize the attempt, and nothing else (no customer data). The amount is a string,
 * as in the API.
 */
record OrderCreatedPayload(UUID orderId, UUID reservationId, UUID paymentAttemptId,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount, String currency) {
}
