package com.flashforge.inventory.domain;

import java.util.UUID;

import com.flashforge.shared.error.InvalidRequestException;

/**
 * A validated Admin stock adjustment ({@code ApiSpecification.md} §5, INV-003): {@code on_hand} changes by
 * {@code delta}; {@code reason} is required and recorded in the audit log and the {@code InventoryAdjusted} event.
 *
 * @param delta a JSON integer other than 0; negative removes stock
 * @param reason stripped of leading and trailing whitespace, 1–{@value #MAX_REASON_LENGTH} characters
 */
public record AdjustmentRequest(UUID productId, int delta, String reason) {

    public static final int MAX_REASON_LENGTH = 500;

    /**
     * @param productId from the path; never {@code null} there
     * @throws InvalidRequestException if a value breaks a rule
     */
    public static AdjustmentRequest of(UUID productId, Integer delta, String reason) {
        if (productId == null) {
            throw new InvalidRequestException("productId is required");
        }
        if (delta == null) {
            throw new InvalidRequestException("delta is required");
        }
        if (delta == 0) {
            throw new InvalidRequestException("delta must not be 0");
        }
        if (reason == null || reason.isBlank()) {
            throw new InvalidRequestException("reason is required");
        }
        String stripped = reason.strip();
        if (stripped.length() > MAX_REASON_LENGTH) {
            throw new InvalidRequestException("reason must be at most " + MAX_REASON_LENGTH + " characters");
        }
        return new AdjustmentRequest(productId, delta, stripped);
    }
}
