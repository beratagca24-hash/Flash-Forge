package com.flashforge.inventory.infrastructure;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.flashforge.inventory.domain.StockLevel;
import com.flashforge.shared.query.SortOrder;
import com.flashforge.shared.query.SqlConditions;

/**
 * The Admin stock list ({@code GET /admin/inventory}, INV-001, OPS-001): reads {@code inventory} without locks and
 * joins the caller's read-only transaction. SQL is built only from the fragments below; values are bound.
 */
@Repository
public class InventoryListRepository {

    /** API sort field → column: the allowlist of {@code sort}. */
    public static final Map<String, String> SORT_COLUMNS = Map.of(
            "updatedAt", "updated_at",
            "onHand", "on_hand_quantity",
            "reserved", "reserved_quantity",
            "available", "(on_hand_quantity - reserved_quantity)");

    private static final String SELECT = """
            SELECT product_id, on_hand_quantity, reserved_quantity, updated_at
              FROM inventory""";

    private final JdbcClient jdbcClient;

    public InventoryListRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public List<StockLevel> findPage(Filter filter, SortOrder sort, int limit, long offset) {
        SqlConditions conditions = conditions(filter);
        return jdbcClient.sql(SELECT + conditions.where() + SqlConditions.orderBy(sort, SORT_COLUMNS, "product_id")
                        + " LIMIT :limit OFFSET :offset")
                .params(conditions.parameters())
                .param("limit", limit)
                .param("offset", offset)
                .query(InventoryRepository::stockLevel)
                .list();
    }

    public long count(Filter filter) {
        SqlConditions conditions = conditions(filter);
        return jdbcClient.sql("SELECT count(*) FROM inventory" + conditions.where())
                .params(conditions.parameters())
                .query(Long.class)
                .single();
    }

    private static SqlConditions conditions(Filter filter) {
        SqlConditions conditions = new SqlConditions();
        if (filter.productId() != null) {
            conditions.add("product_id = :productId", "productId", filter.productId());
        }
        return conditions;
    }

    /** @param productId {@code null}: every product */
    public record Filter(UUID productId) {
    }
}
