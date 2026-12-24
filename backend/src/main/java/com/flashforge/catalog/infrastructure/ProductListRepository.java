package com.flashforge.catalog.infrastructure;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.flashforge.catalog.domain.ProductListing;
import com.flashforge.catalog.domain.ProductStatus;
import com.flashforge.shared.query.SortOrder;
import com.flashforge.shared.query.SqlConditions;

/**
 * Storefront reads of {@code products} (CAT-002, CAM-004): only customer-visible products, without locks; joins the
 * caller's read-only transaction. SQL is built only from the fragments below; values are bound.
 *
 * <p>A product is visible to customers only while it is {@code ACTIVE}: an {@code INACTIVE} or {@code ARCHIVED}
 * product cannot be reserved ({@code Architecture.md} §6.11), so the storefront neither lists nor shows it.
 */
@Repository
public class ProductListRepository {

    /** API sort field → column: the allowlist of {@code sort}. */
    public static final Map<String, String> SORT_COLUMNS = Map.of(
            "name", "name",
            "unitPrice", "unit_price",
            "createdAt", "created_at");

    /** The only status a customer sees. */
    static final ProductStatus VISIBLE_STATUS = ProductStatus.ACTIVE;

    private static final String COLUMNS = "id, sku, name, description, unit_price, currency, status";

    private final JdbcClient jdbcClient;

    public ProductListRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public List<VisibleProduct> findPage(Filter filter, SortOrder sort, int limit, long offset) {
        SqlConditions conditions = conditions(filter);
        return jdbcClient.sql("SELECT " + COLUMNS + " FROM products" + conditions.where()
                        + SqlConditions.orderBy(sort, SORT_COLUMNS, "id") + " LIMIT :limit OFFSET :offset")
                .params(conditions.parameters())
                .param("limit", limit)
                .param("offset", offset)
                .query((rs, rowNum) -> visibleProduct(rs))
                .list();
    }

    public long count(Filter filter) {
        SqlConditions conditions = conditions(filter);
        return jdbcClient.sql("SELECT count(*) FROM products" + conditions.where())
                .params(conditions.parameters())
                .query(Long.class)
                .single();
    }

    /** Empty if there is no such product or customers do not see it. */
    public Optional<VisibleProduct> findVisible(UUID productId) {
        return jdbcClient.sql("SELECT " + COLUMNS + " FROM products WHERE id = :id AND status = :status")
                .param("id", productId)
                .param("status", VISIBLE_STATUS.name())
                .query((rs, rowNum) -> visibleProduct(rs))
                .optional();
    }

    /** The listings of the given products that customers see, in one query; other IDs are left out. */
    public List<ProductListing> findVisibleListings(Collection<UUID> productIds) {
        if (productIds.isEmpty()) {
            return List.of();
        }
        return jdbcClient.sql("""
                        SELECT id, sku, name, unit_price, currency
                          FROM products
                         WHERE id IN (:ids) AND status = :status
                        """)
                .param("ids", List.copyOf(productIds))
                .param("status", VISIBLE_STATUS.name())
                .query((rs, rowNum) -> new ProductListing(rs.getObject("id", UUID.class), rs.getString("sku"),
                        rs.getString("name"), rs.getBigDecimal("unit_price"), rs.getString("currency")))
                .list();
    }

    private static SqlConditions conditions(Filter filter) {
        SqlConditions conditions = new SqlConditions().add("status = :status", "status", VISIBLE_STATUS);
        if (filter.text() != null) {
            // A case-insensitive substring of the name or the SKU; the client's % and _ match only themselves.
            conditions.add("(name ILIKE :pattern ESCAPE '\\' OR sku ILIKE :pattern ESCAPE '\\')", "pattern",
                    "%" + escapeLike(filter.text()) + "%");
        }
        return conditions;
    }

    private static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static VisibleProduct visibleProduct(ResultSet rs) throws SQLException {
        return new VisibleProduct(rs.getObject("id", UUID.class), rs.getString("sku"), rs.getString("name"),
                rs.getString("description"), rs.getBigDecimal("unit_price"), rs.getString("currency"),
                ProductStatus.valueOf(rs.getString("status")));
    }

    /** @param text {@code null}: no text filter */
    public record Filter(String text) {
    }

    public record VisibleProduct(UUID id, String sku, String name, String description,
            BigDecimal unitPrice, String currency, ProductStatus status) {
    }
}
