package com.flashforge.catalog.domain;

import java.util.UUID;

import com.flashforge.shared.error.BusinessException;
import com.flashforge.shared.error.ErrorCode;

public final class ProductNotFoundException extends BusinessException {

    public ProductNotFoundException(UUID productId) {
        super(ErrorCode.PRODUCT_NOT_FOUND, "Product " + productId + " was not found.");
    }
}
