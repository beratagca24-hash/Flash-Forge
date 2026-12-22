package com.flashforge.catalog.application;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.flashforge.catalog.domain.ProductSummary;
import com.flashforge.catalog.infrastructure.ProductRepository;

/** What other modules may ask about products. */
@Service
public class ProductCatalog {

    private final ProductRepository products;

    public ProductCatalog(ProductRepository products) {
        this.products = products;
    }

    /** Reads without a lock; joins the caller's transaction. Empty if there is no such product. */
    public Optional<ProductSummary> find(UUID productId) {
        return products.findSummary(productId);
    }
}
