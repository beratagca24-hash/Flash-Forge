package com.flashforge.catalog.application;

import java.math.BigDecimal;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.flashforge.catalog.domain.ProductStatus;

/**
 * The storefront product detail ({@code GET /products/{productId}}, {@code ApiSpecification.md} §4.2): the list row
 * and the description. No stock or other internal field; {@code unitPrice} is a string ({@code "1299.90"}).
 *
 * @param description {@code null} if the product has none
 */
public record ProductDetailsView(UUID id, String sku, String name, String description,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal unitPrice, String currency, ProductStatus status) {
}
