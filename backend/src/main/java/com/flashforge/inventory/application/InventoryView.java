package com.flashforge.inventory.application;

import java.time.Instant;
import java.util.UUID;

import com.flashforge.catalog.domain.ProductStatus;

/**
 * One row of the Admin stock list ({@code GET /admin/inventory}, INV-001): the product's stock with
 * {@code available = onHand - reserved}, and the product's SKU, name and status for display.
 */
public record InventoryView(UUID productId, String sku, String name, ProductStatus productStatus, long onHand,
        long reserved, long available, Instant updatedAt) {
}
