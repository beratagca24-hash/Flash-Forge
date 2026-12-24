package com.flashforge.catalog.domain;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * The product fields a storefront page shows next to another module's data, such as a campaign offer (CAM-004).
 * Only customer-visible products have a listing.
 *
 * @param unitPrice the regular price, not a campaign price
 */
public record ProductListing(UUID id, String sku, String name, BigDecimal unitPrice, String currency) {
}
