package com.flashforge.inventory.domain;

import java.util.UUID;

import com.flashforge.shared.error.BusinessException;
import com.flashforge.shared.error.ErrorCode;

/**
 * The adjustment would bring the product's on-hand stock below its reserved quantity ({@code DatabaseDesign.md}
 * §3.4): {@code 409 INVENTORY_ADJUSTMENT_CONFLICT}. Nothing was changed.
 */
public final class InventoryAdjustmentConflictException extends BusinessException {

    private final UUID productId;
    private final int delta;

    public InventoryAdjustmentConflictException(UUID productId, int delta) {
        super(ErrorCode.INVENTORY_ADJUSTMENT_CONFLICT, "Adjusting product " + productId + " by " + delta
                + " would bring its on-hand stock below the reserved quantity");
        this.productId = productId;
        this.delta = delta;
    }

    public UUID productId() {
        return productId;
    }

    public int delta() {
        return delta;
    }
}
