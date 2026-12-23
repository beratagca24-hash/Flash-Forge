package com.flashforge.inventory.application;

import java.util.UUID;

/**
 * Payload of the {@code InventoryAdjusted} event, schema version 1 ({@code Architecture.md} §6.9): the change, its
 * reason and the Admin who made it, nothing else.
 */
record InventoryAdjustedPayload(UUID productId, int delta, String reason, UUID actorUserId) {
}
