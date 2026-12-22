package com.flashforge.catalog.domain;

import com.flashforge.shared.error.BusinessException;
import com.flashforge.shared.error.ErrorCode;

public final class SkuAlreadyExistsException extends BusinessException {

    public SkuAlreadyExistsException(String sku) {
        super(ErrorCode.PRODUCT_SKU_ALREADY_EXISTS, "A product with SKU " + sku + " already exists.");
    }
}
