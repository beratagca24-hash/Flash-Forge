package com.flashforge.catalog.domain;

import java.util.UUID;

/** The product fields an Admin list shows next to another module's data (e.g. the stock list, INV-001). */
public record ProductLabel(UUID id, String sku, String name, ProductStatus status) {
}
