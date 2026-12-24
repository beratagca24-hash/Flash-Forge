package com.flashforge.catalog.application;

import java.math.BigDecimal;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.flashforge.catalog.domain.ProductStatus;

/**
 * One row of the storefront product list ({@code GET /products}, {@code ApiSpecification.md} §4.1). No stock or
 * other internal field; {@code unitPrice} is a string ({@code "1299.90"}).
 */
public record ProductListItemView(UUID id, String sku, String name,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal unitPrice, String currency, ProductStatus status) {
}
