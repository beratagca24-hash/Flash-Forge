package com.flashforge.inventory.application;

import java.time.Instant;
import java.util.UUID;

/**
 * The response of an Admin stock adjustment ({@code POST /admin/inventory/{productId}/adjustments}, INV-003): the
 * applied change and the stock right after it. It is also the body stored with the idempotency record and replayed
 * unchanged, so a replay shows the stock as it was after the original adjustment, not the current stock.
 */
public record InventoryAdjustmentView(UUID productId, int delta, String reason, long onHand, long reserved,
        long available, Instant updatedAt) {
}
