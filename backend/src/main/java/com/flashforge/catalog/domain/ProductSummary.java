package com.flashforge.catalog.domain;

import java.util.UUID;

/** The product fields another module needs to sell it. */
public record ProductSummary(UUID id, String currency, ProductStatus status) {

    /** Only an {@code ACTIVE} product can be reserved or sold ({@code Architecture.md} §6.11). */
    public boolean purchasable() {
        return status == ProductStatus.ACTIVE;
    }
}
