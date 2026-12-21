package com.flashforge.inventory.domain;

import java.util.UUID;

import com.flashforge.shared.error.BusinessException;
import com.flashforge.shared.error.ErrorCode;

/**
 * No inventory row exists for the product. Every product gets its inventory row when it is created,
 * so this means the product itself is unknown; the API reports it as {@code PRODUCT_NOT_FOUND}.
 */
public final class ProductInventoryNotFoundException extends BusinessException {

    private final UUID productId;

    public ProductInventoryNotFoundException(UUID productId) {
        super(ErrorCode.PRODUCT_NOT_FOUND, "No inventory found for product " + productId);
        this.productId = productId;
    }

    public UUID productId() {
        return productId;
    }
}
