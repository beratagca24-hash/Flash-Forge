package com.flashforge.inventory.application;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.flashforge.catalog.application.ProductCatalog;
import com.flashforge.catalog.domain.ProductLabel;
import com.flashforge.inventory.domain.StockLevel;
import com.flashforge.inventory.infrastructure.InventoryListRepository;
import com.flashforge.shared.query.ListDefinition;
import com.flashforge.shared.query.ListParameters;
import com.flashforge.shared.query.PageView;
import com.flashforge.shared.query.SortOrder;

/**
 * The stock view (INV-001): {@code available = on_hand - reserved} per product, as the Admin stock list
 * ({@code GET /admin/inventory}, OPS-001). No lock is taken.
 */
@Service
public class InventoryQueries {

    static final String PRODUCT_ID = "productId";

    /** Filters, sort fields and default order of {@code GET /admin/inventory}. */
    static final ListDefinition LIST = new ListDefinition(Set.of(PRODUCT_ID),
            InventoryListRepository.SORT_COLUMNS.keySet(), SortOrder.descending("updatedAt"));

    private final InventoryListRepository inventory;
    private final ProductCatalog productCatalog;

    public InventoryQueries(InventoryListRepository inventory, ProductCatalog productCatalog) {
        this.inventory = inventory;
        this.productCatalog = productCatalog;
    }

    /**
     * One page of the stock list.
     *
     * <p>The page, the total and the product labels are three reads in two modules; a read-only REPEATABLE READ
     * transaction makes them see one snapshot, so the total always matches the rows a client pages through at that
     * moment. It never waits for locks and never fails with a serialization error (ADR-011, 22.12.2026 addendum).
     *
     * @param query the request's query parameters
     * @throws com.flashforge.shared.error.InvalidRequestException if a parameter breaks a rule
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<InventoryView> list(Map<String, List<String>> query) {
        ListParameters parameters = ListParameters.parse(query, LIST);
        InventoryListRepository.Filter filter = new InventoryListRepository.Filter(
                parameters.uuid(PRODUCT_ID).orElse(null));
        List<StockLevel> rows = inventory.findPage(filter, parameters.sort(), parameters.size(), parameters.offset());
        long total = inventory.count(filter);
        Map<UUID, ProductLabel> labels = productCatalog.labels(rows.stream().map(StockLevel::productId).toList());
        List<InventoryView> items = rows.stream().map(row -> view(row, labels.get(row.productId()))).toList();
        return PageView.of(items, parameters, total);
    }

    private static InventoryView view(StockLevel row, ProductLabel product) {
        if (product == null) {
            // fk_inventory_product: every inventory row has its product, and products are never deleted.
            throw new IllegalStateException("Inventory row without a product: " + row.productId());
        }
        return new InventoryView(row.productId(), product.sku(), product.name(), product.status(), row.onHand(),
                row.reserved(), row.available(), row.updatedAt());
    }
}
