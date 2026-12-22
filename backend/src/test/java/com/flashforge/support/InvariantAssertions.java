package com.flashforge.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Checks stock invariants against the persisted database state, not against values reported by the
 * code under test (TEST-002, TestingStrategy.md §3.1).
 *
 * <p>Covers the inventory invariants and invariant 5 of Architecture.md §6.0 (reserved = sum of the
 * reservations that hold stock). Invariant 5 holds only where stock is reserved through reservations, not
 * where a test calls the inventory module directly.
 */
public class InvariantAssertions {

    private final JdbcClient jdbcClient;

    public InvariantAssertions(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public StockSnapshot stockOf(UUID productId) {
        return jdbcClient.sql("""
                        SELECT on_hand_quantity, reserved_quantity
                          FROM inventory
                         WHERE product_id = :productId
                        """)
                .param("productId", productId)
                .query((rs, rowNum) -> new StockSnapshot(rs.getLong("on_hand_quantity"), rs.getLong("reserved_quantity")))
                .single();
    }

    /** No inventory row anywhere has negative stock or more reserved than on hand. */
    public void assertNoInventoryRowViolatesStockBounds() {
        List<UUID> violatingProducts = jdbcClient.sql("""
                        SELECT product_id
                          FROM inventory
                         WHERE on_hand_quantity < 0
                            OR reserved_quantity < 0
                            OR reserved_quantity > on_hand_quantity
                        """)
                .query(UUID.class)
                .list();
        assertThat(violatingProducts).as("inventory rows violating stock bounds").isEmpty();
    }

    /**
     * Invariant 5: for every product, {@code reserved_quantity} equals the quantity of its {@code ACTIVE} and
     * {@code PAYMENT_PENDING} reservations.
     */
    public void assertReservedQuantityMatchesHoldingReservations() {
        List<UUID> mismatchedProducts = jdbcClient.sql("""
                        SELECT i.product_id
                          FROM inventory i
                          LEFT JOIN (SELECT ri.product_id, sum(ri.quantity) AS held
                                       FROM reservation_items ri
                                       JOIN reservations r ON r.id = ri.reservation_id
                                      WHERE r.status IN ('ACTIVE', 'PAYMENT_PENDING')
                                      GROUP BY ri.product_id) h ON h.product_id = i.product_id
                         WHERE i.reserved_quantity <> coalesce(h.held, 0)
                        """)
                .query(UUID.class)
                .list();
        assertThat(mismatchedProducts).as("products whose reserved quantity differs from their reservations")
                .isEmpty();
    }

    public record StockSnapshot(long onHand, long reserved) {

        public long available() {
            return onHand - reserved;
        }
    }
}
