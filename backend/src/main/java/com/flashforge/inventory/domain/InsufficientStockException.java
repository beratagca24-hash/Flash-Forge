package com.flashforge.inventory.domain;

import java.util.UUID;

import com.flashforge.shared.error.BusinessException;
import com.flashforge.shared.error.ErrorCode;

/** The product exists but its available quantity ({@code on_hand - reserved}) is below the request. */
public final class InsufficientStockException extends BusinessException {

    private final UUID productId;
    private final int requestedQuantity;

    public InsufficientStockException(UUID productId, int requestedQuantity) {
        super(ErrorCode.INSUFFICIENT_STOCK, "Insufficient stock for product " + productId + " (requested " + requestedQuantity + ")");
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
