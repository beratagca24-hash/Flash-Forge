package com.flashforge.catalog.application;

import java.math.BigDecimal;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.flashforge.catalog.domain.Product;
import com.flashforge.catalog.domain.ProductNotFoundException;
import com.flashforge.catalog.infrastructure.ProductRepository;
import com.flashforge.shared.transaction.CommandTransaction;

/** What other modules may ask about product prices. */
@Service
public class ProductPrices {

    private final ProductRepository products;

    public ProductPrices(ProductRepository products) {
        this.products = products;
    }

    /**
     * Locks the product row ({@code FOR UPDATE}) until the caller's transaction ends and returns its unit price.
     * A campaign price write and a product price update both take this lock before comparing the two prices,
     * so {@code sale_price > unit_price} can never be committed ({@code DatabaseDesign.md} §3.3, C-12).
     *
     * @throws ProductNotFoundException if there is no such product
     */
    @CommandTransaction
    public BigDecimal lockUnitPrice(UUID productId) {
        return products.findForUpdate(productId)
                .map(Product::unitPrice)
                .orElseThrow(() -> new ProductNotFoundException(productId));
    }
}
