package com.flashforge.reservation.domain;

import java.util.List;
import java.util.UUID;

import com.flashforge.shared.error.InvalidRequestException;

/**
 * A validated request for a reservation ({@code ApiSpecification.md} §4.5). In the MVP a reservation holds
 * exactly one product; several items are rejected, even for the same product (no merging).
 */
public record ReservationRequest(UUID campaignId, UUID productId, int quantity) {

    /** One item as the client sent it; any field may be missing. */
    public record Line(UUID productId, Integer quantity) {
    }

    /**
     * @param maxQuantity the configured upper bound ({@code flashforge.reservation.max-quantity}); independent of
     *     the per-customer campaign limit (CAM-003)
     * @throws InvalidRequestException if a value breaks a rule
     */
    public static ReservationRequest of(UUID campaignId, List<Line> items, int maxQuantity) {
        if (campaignId == null) {
            // There is no sale without a campaign (Architecture.md §6.11).
            throw new InvalidRequestException("campaignId is required");
        }
        if (items == null || items.isEmpty()) {
            throw new InvalidRequestException("items must contain one item");
        }
        if (items.size() > 1) {
            throw new InvalidRequestException("a reservation holds exactly one item");
        }
        Line line = items.getFirst();
        if (line == null || line.productId() == null) {
            throw new InvalidRequestException("items[0].productId is required");
        }
        if (line.quantity() == null) {
            throw new InvalidRequestException("items[0].quantity is required");
        }
        int quantity = line.quantity();
        if (quantity < 1 || quantity > maxQuantity) {
            throw new InvalidRequestException("items[0].quantity must be between 1 and " + maxQuantity);
        }
        return new ReservationRequest(campaignId, line.productId(), quantity);
    }

    /**
     * The request content in a fixed form, for the idempotency hash (ADR-007): field order, whitespace and
     * ignored fields of the original body do not change it.
     */
    public String canonicalForm() {
        return "{\"campaignId\":\"" + campaignId + "\",\"items\":[{\"productId\":\"" + productId
                + "\",\"quantity\":" + quantity + "}]}";
    }
}
