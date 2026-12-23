package com.flashforge.inventory.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * A product's inventory row as stored ({@code DatabaseDesign.md} §3.4). The available quantity is derived, never
 * stored.
 */
public record StockLevel(UUID productId, long onHand, long reserved, Instant updatedAt) {

    /** {@code on_hand - reserved} (INV-001); never negative ({@code ck_inventory_reserved_within_on_hand}). */
    public long available() {
        return onHand - reserved;
    }
}
