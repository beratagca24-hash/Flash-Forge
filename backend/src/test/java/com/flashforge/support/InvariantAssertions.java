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
 * event (RES-004), and, since ORD-001, the cross-entity invariants 1–4 of §6.0 and the agreement of every order
 * with its reservation, payment attempt and {@code OrderCreated} event.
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

    /**
     * Invariants 1–4 of {@code Architecture.md} §6.0, for every reservation: {@code ACTIVE} or {@code EXPIRED}
     * has no order; {@code PAYMENT_PENDING} ⇔ order {@code PENDING_PAYMENT} ⇔ attempt {@code PENDING} or
     * {@code UNKNOWN}; {@code CONFIRMED} ⇔ {@code CONFIRMED} ⇔ {@code SUCCEEDED}; {@code RELEASED} ⇔
     * {@code PAYMENT_FAILED} ⇔ {@code FAILED} or {@code VOIDED}. Every order has a reservation (foreign key), so
     * checking from the reservations covers every order too.
     */
    public void assertReservationOrderAndPaymentStatesAgree() {
        List<UUID> mismatched = jdbcClient.sql("""
                        SELECT r.id
                          FROM reservations r
                          LEFT JOIN orders o ON o.reservation_id = r.id
                          LEFT JOIN payment_attempts a ON a.order_id = o.id
                         WHERE NOT coalesce(
                                  (r.status IN ('ACTIVE', 'EXPIRED') AND o.id IS NULL)
                               OR (r.status = 'PAYMENT_PENDING' AND o.status = 'PENDING_PAYMENT'
                                   AND a.status IN ('PENDING', 'UNKNOWN'))
                               OR (r.status = 'CONFIRMED' AND o.status = 'CONFIRMED' AND a.status = 'SUCCEEDED')
                               OR (r.status = 'RELEASED' AND o.status = 'PAYMENT_FAILED'
                                   AND a.status IN ('FAILED', 'VOIDED')), false)
                        """)
                .query(UUID.class)
                .list();
        assertThat(mismatched).as("reservations whose order and payment attempt break invariants 1-4").isEmpty();
    }

    /**
     * What T2 writes, for every order: exactly one item, equal to the reservation's item and price snapshot, with
     * {@code line_total = unit_price × quantity}; the total is the sum of the lines and the currency the
     * snapshot's; exactly one payment attempt (MVP), number 1, with the order's amount and currency; exactly one
     * {@code OrderCreated} event whose payload names this order, its reservation and its attempt with the same
     * amount and currency.
     */
    public void assertEveryOrderMatchesItsReservationAttemptAndEvent() {
        List<UUID> mismatched = jdbcClient.sql("""
                        SELECT o.id
                          FROM orders o
                          JOIN reservation_items ri ON ri.reservation_id = o.reservation_id
                          LEFT JOIN (SELECT order_id, count(*) AS items, min(product_id::text) AS product_id,
                                            sum(quantity) AS quantity, min(unit_price) AS unit_price,
                                            sum(line_total) AS total, bool_and(line_total = unit_price * quantity) AS exact
                                       FROM order_items GROUP BY order_id) oi ON oi.order_id = o.id
                          LEFT JOIN (SELECT order_id, count(*) AS attempts, min(id::text) AS id,
                                            min(attempt_number) AS attempt_number, min(amount) AS amount,
                                            min(currency) AS currency
                                       FROM payment_attempts GROUP BY order_id) a ON a.order_id = o.id
                          LEFT JOIN (SELECT aggregate_id, count(*) AS events, min(payload::text)::jsonb AS payload
                                       FROM outbox_events
                                      WHERE event_type = 'OrderCreated' AND aggregate_type = 'ORDER'
                                      GROUP BY aggregate_id) e ON e.aggregate_id = o.id
                         WHERE NOT coalesce(
                                   oi.items = 1 AND oi.exact
                               AND oi.product_id = ri.product_id::text AND oi.quantity = ri.quantity
                               AND oi.unit_price = ri.unit_price
                               AND o.total_amount = oi.total AND o.currency = ri.currency
                               AND a.attempts = 1 AND a.attempt_number = 1
                               AND a.amount = o.total_amount AND a.currency = o.currency
                               AND e.events = 1
                               AND e.payload ->> 'orderId' = o.id::text
                               AND e.payload ->> 'reservationId' = o.reservation_id::text
                               AND e.payload ->> 'paymentAttemptId' = a.id
                               AND (e.payload ->> 'amount')::numeric = o.total_amount
                               AND e.payload ->> 'currency' = o.currency, false)
                        """)
                .query(UUID.class)
                .list();
        List<UUID> orphanEvents = jdbcClient.sql("""
                        SELECT e.aggregate_id
                          FROM outbox_events e
                          LEFT JOIN orders o ON o.id = e.aggregate_id
                         WHERE e.event_type = 'OrderCreated' AND o.id IS NULL
                        """)
                .query(UUID.class)
                .list();
        assertThat(mismatched).as("orders that differ from their reservation, attempt or OrderCreated event")
                .isEmpty();
        assertThat(orphanEvents).as("OrderCreated events without an order").isEmpty();
    }

    public record StockSnapshot(long onHand, long reserved) {

        public long available() {
            return onHand - reserved;
        }
    }
}
