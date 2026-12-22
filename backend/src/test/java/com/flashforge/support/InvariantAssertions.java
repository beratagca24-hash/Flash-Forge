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
 * where a test calls the inventory module directly. Also checks that each reservation has its
 * {@code ReservationCreated} outbox event (OUT-001) and each expired reservation its {@code ReservationExpired}
 * event (RES-004).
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

    /**
     * Outbox atomicity of T1 (OUT-001, ADR-005): every reservation has exactly one {@code ReservationCreated} event
     * for it, and every such event belongs to a reservation that exists.
     */
    public void assertEveryReservationHasExactlyOneCreatedEvent() {
        List<UUID> mismatched = jdbcClient.sql("""
                        SELECT coalesce(r.id, e.aggregate_id)
                          FROM reservations r
                          FULL JOIN (SELECT aggregate_id, count(*) AS events
                                       FROM outbox_events
                                      WHERE event_type = 'ReservationCreated' AND aggregate_type = 'RESERVATION'
                                      GROUP BY aggregate_id) e ON e.aggregate_id = r.id
                         WHERE r.id IS NULL OR e.aggregate_id IS NULL OR e.events <> 1
                        """)
                .query(UUID.class)
                .list();
        assertThat(mismatched).as("reservations without exactly one ReservationCreated event, or events without one")
                .isEmpty();
    }

    /**
     * Outbox atomicity of T3 (RES-004): every {@code EXPIRED} reservation has exactly one
     * {@code ReservationExpired} event, and every such event belongs to an {@code EXPIRED} reservation. An expiry
     * that was applied twice, or rolled back without its event, breaks this.
     */
    public void assertEveryExpiredReservationHasExactlyOneExpiredEvent() {
        List<UUID> mismatched = jdbcClient.sql("""
                        SELECT coalesce(r.id, e.aggregate_id)
                          FROM (SELECT id FROM reservations WHERE status = 'EXPIRED') r
                          FULL JOIN (SELECT aggregate_id, count(*) AS events
                                       FROM outbox_events
                                      WHERE event_type = 'ReservationExpired' AND aggregate_type = 'RESERVATION'
                                      GROUP BY aggregate_id) e ON e.aggregate_id = r.id
                         WHERE r.id IS NULL OR e.aggregate_id IS NULL OR e.events <> 1
                        """)
                .query(UUID.class)
                .list();
        assertThat(mismatched).as("expired reservations without exactly one ReservationExpired event, or events"
                + " without one").isEmpty();
    }

    public record StockSnapshot(long onHand, long reserved) {

        public long available() {
            return onHand - reserved;
        }
    }
}
