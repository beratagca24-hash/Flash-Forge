package com.flashforge.inventory.domain;

import java.util.UUID;

import com.flashforge.shared.error.BusinessException;

/** The product exists but its available quantity ({@code on_hand - reserved}) is below the request. */
public final class InsufficientStockException extends BusinessException {

    public static final String CODE = "INSUFFICIENT_STOCK";

    private final UUID productId;
    private final int requestedQuantity;

    public InsufficientStockException(UUID productId, int requestedQuantity) {
        super(CODE, "Insufficient stock for product " + productId + " (requested " + requestedQuantity + ")");
        this.productId = productId;
        this.requestedQuantity = requestedQuantity;
    }

    public UUID productId() {
        return productId;
    }

    public int requestedQuantity() {
        return requestedQuantity;
    }
}
