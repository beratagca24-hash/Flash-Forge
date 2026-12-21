package com.flashforge.inventory.domain;

import java.util.UUID;

import com.flashforge.shared.error.BusinessException;

/**
 * No inventory row exists for the product. Every product gets its inventory row when it is created,
 * so this means the product itself is unknown; the API reports it as {@code PRODUCT_NOT_FOUND}.
 */
public final class ProductInventoryNotFoundException extends BusinessException {

    public static final String CODE = "PRODUCT_NOT_FOUND";

    private final UUID productId;

    public ProductInventoryNotFoundException(UUID productId) {
        super(CODE, "No inventory found for product " + productId);
        this.productId = productId;
    }

    public UUID productId() {
        return productId;
    }
}
