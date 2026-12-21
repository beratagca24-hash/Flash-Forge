package com.flashforge.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Checks stock invariants against the persisted database state, not against values reported by the
 * code under test (TEST-002, TestingStrategy.md §3.1).
 *
 * <p>Covers the inventory invariants that exist in this phase. Invariant 5 of Architecture.md §6.0
 * (reserved = sum of active reservations) is added with the reservation tables (DB-005).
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

    public record StockSnapshot(long onHand, long reserved) {

        public long available() {
            return onHand - reserved;
        }
    }
}
