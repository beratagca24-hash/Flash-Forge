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
 * with its reservation, payment attempt and {@code OrderCreated} event. Since PAY-002, invariants 2 and 3 arise from
 * real transitions (T4, T5, T7); the class also checks every payment outcome against its outcome event and against
 * the payment simulator ("no money taken from a failed order"). Since CAM-003 it also checks invariant 6 (the
 * per-customer quota equals the customer's holding reservations), and since INV-003 that every stock adjustment has
 * its audit entry and its event.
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
     * Invariant 6 (CAM-003): for every customer, campaign and product, {@code customer_campaign_quotas.held_quantity}
     * equals the quantity of the customer's {@code ACTIVE}, {@code PAYMENT_PENDING} and {@code CONFIRMED}
     * reservations of that product in that campaign. A row is kept also for offers without a limit, so a missing
     * row counts as zero and holdings without a row break the invariant; a row at zero without holdings is fine.
     * Holds only where reservations are created and changed through their transitions (or fixtures that mirror
     * them).
     */
    public void assertQuotaHeldMatchesHoldingReservations() {
        List<String> mismatched = jdbcClient.sql("""
                        SELECT concat_ws('/', coalesce(q.campaign_id, h.campaign_id), coalesce(q.product_id, h.product_id),
                                         coalesce(q.customer_id, h.customer_id))
                          FROM customer_campaign_quotas q
                          FULL JOIN (SELECT r.campaign_id, ri.product_id, r.customer_id, sum(ri.quantity) AS held
                                       FROM reservations r
                                       JOIN reservation_items ri ON ri.reservation_id = r.id
                                      WHERE r.status IN ('ACTIVE', 'PAYMENT_PENDING', 'CONFIRMED')
                                      GROUP BY r.campaign_id, ri.product_id, r.customer_id) h
                            ON h.campaign_id = q.campaign_id AND h.product_id = q.product_id
                           AND h.customer_id = q.customer_id
                         WHERE coalesce(q.held_quantity, 0) <> coalesce(h.held, 0)
                        """)
                .query(String.class)
                .list();
        assertThat(mismatched).as("campaign/product/customer quotas that differ from the customer's reservations")
                .isEmpty();
    }

    /** What the customer holds of the product in the campaign; zero without a quota row. */
    public long quotaHeld(UUID campaignId, UUID productId, UUID customerId) {
        return jdbcClient.sql("""
                        SELECT coalesce(sum(held_quantity), 0)
                          FROM customer_campaign_quotas
                         WHERE campaign_id = :campaignId AND product_id = :productId AND customer_id = :customerId
                        """)
                .param("campaignId", campaignId)
                .param("productId", productId)
                .param("customerId", customerId)
                .query(Long.class)
                .single();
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

    /**
     * Outbox atomicity of the payment outcomes (PAY-002, §6.0 Outbox column): every {@code SUCCEEDED},
     * {@code FAILED} and {@code VOIDED} attempt has exactly one {@code PaymentSucceeded}, {@code PaymentFailed} (with
     * the attempt's code) or {@code PaymentVoided} event naming it and its order, and no attempt has an outcome event
     * of another status; an attempt has at most one {@code PaymentOutcomeUnknown} (T6 and T6' both leave
     * {@code PENDING}, which happens once), every {@code UNKNOWN} attempt has exactly one, and a {@code PENDING}
     * attempt has none. A transition applied twice, or committed without its event, breaks this.
     */
    public void assertEveryPaymentOutcomeHasExactlyOneEvent() {
        List<UUID> mismatched = jdbcClient.sql("""
                        SELECT a.id
                          FROM payment_attempts a
                          LEFT JOIN (SELECT aggregate_id,
                                            count(*) FILTER (WHERE event_type = 'PaymentSucceeded') AS succeeded,
                                            count(*) FILTER (WHERE event_type = 'PaymentFailed') AS failed,
                                            count(*) FILTER (WHERE event_type = 'PaymentVoided') AS voided,
                                            count(*) FILTER (WHERE event_type = 'PaymentOutcomeUnknown') AS unknown,
                                            bool_and(payload ->> 'paymentAttemptId' = aggregate_id::text) AS same_attempt,
                                            min(payload ->> 'orderId') AS order_id,
                                            max(payload ->> 'orderId') AS other_order_id,
                                            min(payload ->> 'failureCode') AS failure_code
                                       FROM outbox_events
                                      WHERE aggregate_type = 'PAYMENT'
                                      GROUP BY aggregate_id) e ON e.aggregate_id = a.id
                         WHERE NOT coalesce(
                                   (CASE a.status WHEN 'SUCCEEDED' THEN 1 ELSE 0 END) = coalesce(e.succeeded, 0)
                               AND (CASE a.status WHEN 'FAILED' THEN 1 ELSE 0 END) = coalesce(e.failed, 0)
                               AND (CASE a.status WHEN 'VOIDED' THEN 1 ELSE 0 END) = coalesce(e.voided, 0)
                               AND coalesce(e.unknown, 0) <= 1
                               AND (a.status <> 'UNKNOWN' OR e.unknown = 1)
                               AND (a.status <> 'PENDING' OR coalesce(e.unknown, 0) = 0)
                               AND (e.aggregate_id IS NULL OR (e.same_attempt AND e.order_id = a.order_id::text
                                   AND e.other_order_id = a.order_id::text))
                               AND (a.status <> 'FAILED' OR e.failure_code = a.failure_code), false)
                        """)
                .query(UUID.class)
                .list();
        List<UUID> orphanEvents = jdbcClient.sql("""
                        SELECT e.aggregate_id
                          FROM outbox_events e
                          LEFT JOIN payment_attempts a ON a.id = e.aggregate_id
                         WHERE e.aggregate_type = 'PAYMENT' AND a.id IS NULL
                        """)
                .query(UUID.class)
                .list();
        assertThat(mismatched).as("payment attempts without exactly their outcome events").isEmpty();
        assertThat(orphanEvents).as("payment events without an attempt").isEmpty();
    }

    /**
     * The core agrees with the payment provider (ADR-006, ADR-008): a {@code SUCCEEDED} attempt was authorized by
     * the simulator; a {@code FAILED} one was declined with the same code; a {@code VOIDED} one is voided there; and
     * an attempt the simulator authorized is never {@code FAILED} or {@code VOIDED} — money is never taken from an
     * order that ends {@code PAYMENT_FAILED}. An authorized attempt may still be {@code PENDING} or {@code UNKNOWN}
     * until its outcome is applied (handler or reconciliation, PAY-003); its stock then stays reserved (invariant 5).
     */
    public void assertPaymentAttemptsAgreeWithTheProvider() {
        List<UUID> mismatched = jdbcClient.sql("""
                        SELECT a.id
                          FROM payment_attempts a
                          LEFT JOIN payment_simulator.simulated_payments p ON p.payment_attempt_id = a.id
                         WHERE (a.status = 'SUCCEEDED' AND p.status IS DISTINCT FROM 'SUCCEEDED')
                            OR (a.status = 'FAILED' AND (p.status IS DISTINCT FROM 'FAILED'
                                                         OR p.failure_code IS DISTINCT FROM a.failure_code))
                            OR (a.status = 'VOIDED' AND p.status IS DISTINCT FROM 'VOIDED')
                            OR (p.status = 'SUCCEEDED' AND a.status NOT IN ('PENDING', 'UNKNOWN', 'SUCCEEDED'))
                            OR (p.amount IS NOT NULL AND (p.amount <> a.amount OR p.currency <> a.currency))
                        """)
                .query(UUID.class)
                .list();
        assertThat(mismatched).as("payment attempts that disagree with the payment simulator").isEmpty();
    }

    /** Every check of this class that holds after any sequence of real transitions (T1–T7, D0). */
    public void assertAllStateInvariants() {
        assertNoInventoryRowViolatesStockBounds();
        assertReservedQuantityMatchesHoldingReservations();
        assertQuotaHeldMatchesHoldingReservations();
        assertReservationOrderAndPaymentStatesAgree();
        assertEveryOrderMatchesItsReservationAttemptAndEvent();
        assertEveryPaymentOutcomeHasExactlyOneEvent();
        assertPaymentAttemptsAgreeWithTheProvider();
        assertEveryInventoryAdjustmentHasOneAuditEntryAndOneEvent();
    }

    /**
     * INV-003: every Admin stock adjustment wrote one {@code INVENTORY_ADJUSTED} audit entry and one
     * {@code InventoryAdjusted} event in the same transaction, so per product the two agree in number and in the sum
     * of their deltas, and the audit entry names the same actor as the event.
     */
    public void assertEveryInventoryAdjustmentHasOneAuditEntryAndOneEvent() {
        List<UUID> mismatched = jdbcClient.sql("""
                        WITH audit AS (SELECT entity_id AS product_id, count(*) AS entries,
                                              sum(CAST(metadata ->> 'delta' AS bigint)) AS delta,
                                              array_agg(DISTINCT actor_user_id) AS actors
                                         FROM audit_logs WHERE action = 'INVENTORY_ADJUSTED'
                                        GROUP BY entity_id),
                             events AS (SELECT aggregate_id AS product_id, count(*) AS entries,
                                               sum(CAST(payload ->> 'delta' AS bigint)) AS delta,
                                               array_agg(DISTINCT CAST(payload ->> 'actorUserId' AS uuid)) AS actors
                                          FROM outbox_events WHERE event_type = 'InventoryAdjusted'
                                         GROUP BY aggregate_id)
                        SELECT coalesce(a.product_id, e.product_id)
                          FROM audit a
                          FULL JOIN events e ON e.product_id = a.product_id
                         WHERE a.entries IS DISTINCT FROM e.entries
                            OR a.delta IS DISTINCT FROM e.delta
                            OR a.actors IS DISTINCT FROM e.actors
                        """)
                .query(UUID.class)
                .list();
        assertThat(mismatched).as("products whose adjustment audit entries and events disagree").isEmpty();
    }

    public record StockSnapshot(long onHand, long reserved) {

        public long available() {
            return onHand - reserved;
        }
    }
}
