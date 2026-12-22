package com.flashforge.order.infrastructure;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.flashforge.order.domain.OrderStatus;

/**
 * JDBC access to {@code orders} and {@code order_items}. These tables are written only through JDBC (ADR-011); no
 * JPA entity maps them. Methods join the caller's transaction.
 */
@Repository
public class OrderRepository {

    private final JdbcClient jdbcClient;

    public OrderRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /**
     * Inserts a {@code PENDING_PAYMENT} order with a new order number: {@code FF-<year>-<number>}, the year taken
     * from the database clock in UTC and the number from {@code order_number_seq}, zero-padded to at least six
     * digits and never cut (V15). {@code nextval} does not wait for other transactions, and a value is never
     * handed out twice.
     *
     * @param customerId the reservation's customer; {@code fk_orders_reservation} rejects any other
     * @return the order number as stored
     */
    public String insertPendingPayment(UUID id, UUID reservationId, UUID customerId, BigDecimal totalAmount,
            String currency) {
        return jdbcClient.sql("""
                        INSERT INTO orders (id, order_number, reservation_id, customer_id, status, total_amount, currency)
                        SELECT :id,
                               'FF-' || to_char(clock_timestamp() AT TIME ZONE 'UTC', 'YYYY') || '-'
                                   || lpad(seq.value::text, greatest(6, length(seq.value::text)), '0'),
                               :reservationId, :customerId, :status, :totalAmount, :currency
                          FROM (SELECT nextval('order_number_seq') AS value) AS seq
                        RETURNING order_number
                        """)
                .param("id", id)
                .param("reservationId", reservationId)
                .param("customerId", customerId)
                .param("status", OrderStatus.PENDING_PAYMENT.name())
                .param("totalAmount", totalAmount)
                .param("currency", currency)
                .query(String.class)
                .single();
    }

    /** @param unitPrice copied from the reservation's price snapshot; {@code lineTotal = unitPrice × quantity} */
    public void insertItem(UUID id, UUID orderId, UUID productId, int quantity, BigDecimal unitPrice,
            BigDecimal lineTotal) {
        jdbcClient.sql("""
                        INSERT INTO order_items (id, order_id, product_id, quantity, unit_price, line_total)
                        VALUES (:id, :orderId, :productId, :quantity, :unitPrice, :lineTotal)
                        """)
                .param("id", id)
                .param("orderId", orderId)
                .param("productId", productId)
                .param("quantity", quantity)
                .param("unitPrice", unitPrice)
                .param("lineTotal", lineTotal)
                .update();
    }

    /**
     * The customer's order with its items, for {@code GET /orders/{id}}. The ownership condition is part of the
     * query (SEC-003): someone else's order is not found, exactly like an unknown one.
     *
     * @param principalId the logged-in customer
     */
    public Optional<StoredOrder> findOwned(UUID id, UUID principalId) {
        List<StoredRow> rows = jdbcClient.sql("""
                        SELECT o.id, o.order_number, o.reservation_id, o.status, o.total_amount, o.currency,
                               oi.product_id, oi.quantity, oi.unit_price, oi.line_total
                          FROM orders o
                          JOIN order_items oi ON oi.order_id = o.id
                         WHERE o.id = :id AND o.customer_id = :principalId
                         ORDER BY oi.product_id
                        """)
                .param("id", id)
                .param("principalId", principalId)
                .query((rs, rowNum) -> new StoredRow(rs.getObject("id", UUID.class), rs.getString("order_number"),
                        rs.getObject("reservation_id", UUID.class), OrderStatus.valueOf(rs.getString("status")),
                        rs.getBigDecimal("total_amount"), rs.getString("currency"),
                        new StoredItem(rs.getObject("product_id", UUID.class), rs.getInt("quantity"),
                                rs.getBigDecimal("unit_price"), rs.getBigDecimal("line_total"))))
                .list();
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        StoredRow first = rows.getFirst();
        return Optional.of(new StoredOrder(first.id(), first.orderNumber(), first.reservationId(), first.status(),
                first.totalAmount(), first.currency(), rows.stream().map(StoredRow::item).toList()));
    }

    /**
     * A payment outcome transition of the order ({@code Architecture.md} §6.0: T4 → {@code CONFIRMED}, T5/T7 →
     * {@code PAYMENT_FAILED}) as a conditional UPDATE whose WHERE clause is the guard.
     *
     * @return the order's reservation if the row changed; empty if the guard did not hold
     */
    public Optional<UUID> markStatus(UUID id, OrderStatus target, Collection<OrderStatus> sources) {
        return jdbcClient.sql("""
                        UPDATE orders
                           SET status = :target, updated_at = clock_timestamp()
                         WHERE id = :id AND status IN (:sources)
                        RETURNING reservation_id
                        """)
                .param("id", id)
                .param("target", target.name())
                .param("sources", sources.stream().map(OrderStatus::name).toList())
                .query(UUID.class)
                .optional();
    }

    /** @return the ID of the order made from the reservation ({@code uq_orders_reservation}: at most one) */
    public Optional<UUID> findIdByReservation(UUID reservationId) {
        return jdbcClient.sql("SELECT id FROM orders WHERE reservation_id = :reservationId")
                .param("reservationId", reservationId)
                .query(UUID.class)
                .optional();
    }

    /** An order as stored; {@code items} holds exactly one item in the MVP. */
    public record StoredOrder(UUID id, String orderNumber, UUID reservationId, OrderStatus status,
            BigDecimal totalAmount, String currency, List<StoredItem> items) {
    }

    public record StoredItem(UUID productId, int quantity, BigDecimal unitPrice, BigDecimal lineTotal) {
    }

    private record StoredRow(UUID id, String orderNumber, UUID reservationId, OrderStatus status,
            BigDecimal totalAmount, String currency, StoredItem item) {
    }
}
