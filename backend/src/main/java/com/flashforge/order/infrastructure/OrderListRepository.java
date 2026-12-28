package com.flashforge.order.infrastructure;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.flashforge.order.domain.OrderStatus;
import com.flashforge.shared.query.SortOrder;
import com.flashforge.shared.query.SqlConditions;
import com.flashforge.shared.query.SqlStatusCounts;

/**
 * The order lists of the Admin ({@code GET /admin/orders}, OPS-001) and of one customer ({@code GET /orders}): reads
 * {@code orders} without locks and joins the caller's read-only transaction. SQL is built only from the fragments
 * below; values are bound.
 */
@Repository
public class OrderListRepository {

    /** API sort field → column: the allowlist of {@code sort}. */
    public static final Map<String, String> SORT_COLUMNS = Map.of(
            "createdAt", "created_at",
            "updatedAt", "updated_at");

    private final JdbcClient jdbcClient;

    public OrderListRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public List<ListedOrder> findPage(Filter filter, SortOrder sort, int limit, long offset) {
        SqlConditions conditions = conditions(filter);
        return jdbcClient.sql("""
                        SELECT id, order_number, reservation_id, customer_id, status, total_amount, currency,
                               created_at, updated_at
                          FROM orders""" + conditions.where() + SqlConditions.orderBy(sort, SORT_COLUMNS, "id")
                        + " LIMIT :limit OFFSET :offset")
                .params(conditions.parameters())
                .param("limit", limit)
                .param("offset", offset)
                .query((rs, rowNum) -> new ListedOrder(rs.getObject("id", UUID.class), rs.getString("order_number"),
                        rs.getObject("reservation_id", UUID.class), rs.getObject("customer_id", UUID.class),
                        OrderStatus.valueOf(rs.getString("status")), rs.getBigDecimal("total_amount"),
                        rs.getString("currency"), rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                        rs.getObject("updated_at", OffsetDateTime.class).toInstant()))
                .list();
    }

    public long count(Filter filter) {
        SqlConditions conditions = conditions(filter);
        return jdbcClient.sql("SELECT count(*) FROM orders" + conditions.where())
                .params(conditions.parameters())
                .query(Long.class)
                .single();
    }

    /** How many rows are in each status, for the operations summary. */
    public Map<OrderStatus, Long> countByStatus() {
        return SqlStatusCounts.of(jdbcClient, "orders", OrderStatus.class);
    }

    private static SqlConditions conditions(Filter filter) {
        SqlConditions conditions = new SqlConditions();
        if (filter.status() != null) {
            conditions.add("status = :status", "status", filter.status());
        }
        if (filter.customerId() != null) {
            conditions.add("customer_id = :customerId", "customerId", filter.customerId());
        }
        if (filter.reservationId() != null) {
            conditions.add("reservation_id = :reservationId", "reservationId", filter.reservationId());
        }
        if (filter.createdFrom() != null) {
            conditions.add("created_at >= :createdFrom", "createdFrom", filter.createdFrom());
        }
        if (filter.createdTo() != null) {
            conditions.add("created_at < :createdTo", "createdTo", filter.createdTo());
        }
        return conditions;
    }

    /** Every field may be {@code null}: no condition. {@code createdFrom} is inclusive, {@code createdTo} exclusive. */
    public record Filter(OrderStatus status, UUID customerId, UUID reservationId, Instant createdFrom,
            Instant createdTo) {
    }

    /** An order as stored, without its items. */
    public record ListedOrder(UUID id, String orderNumber, UUID reservationId, UUID customerId, OrderStatus status,
            BigDecimal totalAmount, String currency, Instant createdAt, Instant updatedAt) {
    }
}
