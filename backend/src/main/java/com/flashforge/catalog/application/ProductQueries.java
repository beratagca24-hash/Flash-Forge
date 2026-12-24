package com.flashforge.catalog.application;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.flashforge.catalog.domain.ProductNotFoundException;
import com.flashforge.catalog.infrastructure.ProductListRepository;
import com.flashforge.catalog.infrastructure.ProductListRepository.VisibleProduct;
import com.flashforge.shared.query.ListDefinition;
import com.flashforge.shared.query.ListParameters;
import com.flashforge.shared.query.PageView;
import com.flashforge.shared.query.SortOrder;

/**
 * The storefront catalog (CAT-002, {@code ApiSpecification.md} §4.1, §4.2): only products customers see
 * ({@code ACTIVE}). No lock is taken; no session is needed.
 */
@Service
public class ProductQueries {

    /** The text filter: a case-insensitive substring of the name or the SKU. */
    static final String TEXT = "q";

    /** The longest accepted {@code q}; a name has at most 200 characters, a SKU 64. */
    static final int TEXT_MAX_LENGTH = 100;

    /** Filters, sort fields and default order of {@code GET /products}. */
    static final ListDefinition LIST = new ListDefinition(Set.of(TEXT), ProductListRepository.SORT_COLUMNS.keySet(),
            SortOrder.ascending("name"));

    private final ProductListRepository products;

    public ProductQueries(ProductListRepository products) {
        this.products = products;
    }

    /**
     * One page of the visible products. The page and the total are two reads; a read-only REPEATABLE READ
     * transaction makes them see one snapshot, so the total matches the rows (ADR-011, 22.12.2026 addendum).
     *
     * @param query the request's query parameters
     * @throws com.flashforge.shared.error.InvalidRequestException if a parameter breaks a rule
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<ProductListItemView> list(Map<String, List<String>> query) {
        ListParameters parameters = ListParameters.parse(query, LIST);
        ProductListRepository.Filter filter =
                new ProductListRepository.Filter(parameters.text(TEXT, TEXT_MAX_LENGTH).orElse(null));
        List<ProductListItemView> items = products.findPage(filter, parameters.sort(), parameters.size(),
                parameters.offset()).stream().map(ProductQueries::listItem).toList();
        return PageView.of(items, parameters, products.count(filter));
    }

    /**
     * The product, if customers see it. An inactive or archived product is {@code 404}, exactly like an unknown one.
     *
     * @throws ProductNotFoundException if there is no such visible product
     */
    public ProductDetailsView find(UUID productId) {
        VisibleProduct product = products.findVisible(productId)
                .orElseThrow(() -> new ProductNotFoundException(productId));
        return new ProductDetailsView(product.id(), product.sku(), product.name(), product.description(),
                product.unitPrice(), product.currency(), product.status());
    }

    private static ProductListItemView listItem(VisibleProduct product) {
        return new ProductListItemView(product.id(), product.sku(), product.name(), product.unitPrice(),
                product.currency(), product.status());
    }
}
