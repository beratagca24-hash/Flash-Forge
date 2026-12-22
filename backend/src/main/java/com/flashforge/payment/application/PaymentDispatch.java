package com.flashforge.payment.application;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * A dispatched attempt (D0 committed): what its {@code authorize} carries. Amount and currency come from the stored
 * attempt, so every {@code authorize} for it carries the same values ({@code Architecture.md} §6.0, rule 4).
 */
public record PaymentDispatch(UUID orderId, BigDecimal amount, String currency) {

    public PaymentDispatch {
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
    }
}
