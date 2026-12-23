package com.flashforge.catalog.application;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.flashforge.catalog.domain.ProductLabel;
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

    /**
     * The SKU, name and status of each given product, for Admin lists; reads without a lock and joins the caller's
     * transaction. Unknown IDs have no entry.
     */
    public Map<UUID, ProductLabel> labels(Collection<UUID> productIds) {
        return products.findLabels(productIds).stream()
                .collect(Collectors.toMap(ProductLabel::id, Function.identity()));
    }
}
