package com.flashforge.catalog.application;

import java.time.Instant;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.flashforge.catalog.domain.ProductStatus;
import com.flashforge.catalog.infrastructure.ProductRepository;
import com.flashforge.operations.application.StatusCounts;

/** The products of the operations summary. */
@Component
class ProductStatusCounts implements StatusCounts {

    private final ProductRepository products;

    ProductStatusCounts(ProductRepository products) {
        this.products = products;
    }

    @Override
    public Subject subject() {
        return Subject.PRODUCTS;
    }

    @Override
    public Map<ProductStatus, Long> countByStatus(Instant now) {
        return products.countByStatus();
    }
}
