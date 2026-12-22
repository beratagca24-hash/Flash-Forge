package com.flashforge.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.OffsetDateTime;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;

import com.flashforge.support.PostgresIntegrationTest;

/** DB-006: the order tables enforce their own invariants. */
class OrderSchemaIT extends PostgresIntegrationTest {

    @ParameterizedTest
    @ValueSource(strings = {"PENDING_PAYMENT", "CONFIRMED", "PAYMENT_FAILED"})
    void acceptsEveryStatusOfTheStateMachine(String status) {
        UUID customer = testData.createUser();

        assertThatCode(() -> insertOrder(insertReservation(customer), customer, status, "199.80", "TRY"))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "CANCELLED", "PAYMENT_PENDING", "confirmed", ""})
    void rejectsAnUnknownStatus(String status) {
        UUID customer = testData.createUser();
        UUID reservation = insertReservation(customer);

        assertViolates("ck_orders_status", () -> insertOrder(reservation, customer, status, "10.00", "TRY"));
    }

    @Test
    void allowsOnlyOneOrderPerReservation() {
        UUID customer = testData.createUser();
        UUID reservation = insertReservation(customer);
        insertOrder(reservation, customer, "PENDING_PAYMENT", "10.00", "TRY");

        assertViolates("uq_orders_reservation",
                () -> insertOrder(reservation, customer, "PENDING_PAYMENT", "10.00", "TRY"));
    }

    @Test
    void rejectsADuplicateOrderNumber() {
        UUID customer = testData.createUser();
        insertOrder(UUID.randomUUID(), insertReservation(customer), customer, "FF-2026-000001", "PENDING_PAYMENT",
                "10.00", "TRY");
        UUID otherReservation = insertReservation(customer);

        assertViolates("uq_orders_order_number", () -> insertOrder(UUID.randomUUID(), otherReservation, customer,
                "FF-2026-000001", "PENDING_PAYMENT", "10.00", "TRY"));
    }

    @Test
    void rejectsAnUnknownReservation() {
        UUID customer = testData.createUser();

        assertViolates("fk_orders_reservation",
                () -> insertOrder(UUID.randomUUID(), customer, "PENDING_PAYMENT", "10.00", "TRY"));
    }

    /** The order belongs to the customer of its reservation (DatabaseDesign.md §3.7). */
    @Test
    void rejectsAnOrderForAnotherCustomersReservation() {
        UUID owner = testData.createUser();
        UUID otherCustomer = testData.createUser();
        UUID reservation = insertReservation(owner);

        assertViolates("fk_orders_reservation",
                () -> insertOrder(reservation, otherCustomer, "PENDING_PAYMENT", "10.00", "TRY"));
    }

    @Test
    void requiresTheMandatoryColumns() {
        assertThatThrownBy(() -> jdbcClient.sql("""
                        INSERT INTO orders (id, order_number, reservation_id, customer_id, status, total_amount, currency)
                        VALUES (:id, NULL, NULL, NULL, 'PENDING_PAYMENT', 10.00, 'TRY')
                        """).param("id", UUID.randomUUID()).update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("null value");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.00", "-1.00"})
    void rejectsANonPositiveTotal(String total) {
        UUID customer = testData.createUser();
        UUID reservation = insertReservation(customer);

        assertViolates("ck_orders_total_amount_positive",
                () -> insertOrder(reservation, customer, "PENDING_PAYMENT", total, "TRY"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"try", "TR", "TRYY", "T1Y"})
    void rejectsAMalformedCurrency(String currency) {
        UUID customer = testData.createUser();
        UUID reservation = insertReservation(customer);

        assertThatThrownBy(() -> insertOrder(reservation, customer, "PENDING_PAYMENT", "10.00", currency))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void doesNotDeleteAReservationOrCustomerWithAnOrder() {
        UUID customer = testData.createUser();
        UUID reservation = insertReservation(customer);
        insertOrder(reservation, customer, "PENDING_PAYMENT", "10.00", "TRY");

        assertViolates("fk_orders_reservation",
                () -> jdbcClient.sql("DELETE FROM reservations WHERE id = :id").param("id", reservation).update());
        assertThatThrownBy(() -> jdbcClient.sql("DELETE FROM users WHERE id = :id").param("id", customer).update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void setsUpdatedAtFromTheDatabaseClockOnUpdate() {
        UUID customer = testData.createUser();
        UUID order = insertOrder(insertReservation(customer), customer, "PENDING_PAYMENT", "10.00", "TRY");
        OffsetDateTime before = updatedAt(order);

        jdbcClient.sql("UPDATE orders SET status = 'CONFIRMED' WHERE id = :id").param("id", order).update();

        assertThat(updatedAt(order)).isAfter(before);
    }

    @Test
    void anItemSnapshotsQuantityAndPrice() {
        UUID customer = testData.createUser();
        UUID order = insertOrder(insertReservation(customer), customer, "PENDING_PAYMENT", "199.80", "TRY");

        insertItem(order, testData.createProduct(), 2, "99.90", "199.80");

        assertThat(jdbcClient.sql("SELECT line_total FROM order_items WHERE order_id = :order")
                .param("order", order).query(String.class).single()).isEqualTo("199.80");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void rejectsANonPositiveQuantity(int quantity) {
        UUID order = anOrder();
        UUID product = testData.createProduct();

        String lineTotal = (10 * quantity) + ".00"; // consistent with ck_order_items_line_total

        assertViolates("ck_order_items_quantity_positive",
                () -> insertItem(order, product, quantity, "10.00", lineTotal));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.00", "-1.00"})
    void rejectsANonPositiveUnitPrice(String unitPrice) {
        UUID order = anOrder();
        UUID product = testData.createProduct();

        assertViolates("ck_order_items_unit_price_positive", () -> insertItem(order, product, 1, unitPrice, unitPrice));
    }

    @ParameterizedTest
    @ValueSource(strings = {"99.90", "199.79", "199.81", "0.00"})
    void rejectsALineTotalOtherThanQuantityTimesUnitPrice(String lineTotal) {
        UUID order = anOrder();
        UUID product = testData.createProduct();

        assertViolates("ck_order_items_line_total", () -> insertItem(order, product, 2, "99.90", lineTotal));
    }

    @Test
    void rejectsAnItemOfAnUnknownOrderOrProduct() {
        UUID order = anOrder();
        UUID product = testData.createProduct();

        assertViolates("fk_order_items_order", () -> insertItem(UUID.randomUUID(), product, 1, "10.00", "10.00"));
        assertViolates("fk_order_items_product", () -> insertItem(order, UUID.randomUUID(), 1, "10.00", "10.00"));
    }

    @Test
    void doesNotDeleteAnOrderOrProductWithItems() {
        UUID order = anOrder();
        UUID product = testData.createProduct();
        insertItem(order, product, 1, "10.00", "10.00");

        assertViolates("fk_order_items_order",
                () -> jdbcClient.sql("DELETE FROM orders WHERE id = :id").param("id", order).update());
        assertViolates("fk_order_items_product",
                () -> jdbcClient.sql("DELETE FROM products WHERE id = :id").param("id", product).update());
    }

    @Test
    void indexesTheCustomerOrderList() {
        String definition = jdbcClient.sql("""
                        SELECT indexdef FROM pg_indexes
                         WHERE schemaname = 'flashforge' AND indexname = 'ix_orders_customer_created_at'
                        """).query(String.class).single();

        assertThat(definition).contains("(customer_id, created_at DESC)");
    }

    private UUID anOrder() {
        UUID customer = testData.createUser();
        return insertOrder(insertReservation(customer), customer, "PENDING_PAYMENT", "10.00", "TRY");
    }

    private UUID insertReservation(UUID customer) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO reservations (id, customer_id, campaign_id, status, expires_at)
                        VALUES (:id, :customer, :campaign, 'PAYMENT_PENDING', clock_timestamp() + interval '10 minutes')
                        """)
                .param("id", id)
                .param("customer", customer)
                .param("campaign", testData.createDraftCampaign())
                .update();
        return id;
    }

    private UUID insertOrder(UUID reservation, UUID customer, String status, String total, String currency) {
        UUID id = UUID.randomUUID();
        return insertOrder(id, reservation, customer, "FF-" + id.toString().substring(0, 8), status, total, currency);
    }

    private UUID insertOrder(UUID id, UUID reservation, UUID customer, String orderNumber, String status, String total,
            String currency) {
        jdbcClient.sql("""
                        INSERT INTO orders (id, order_number, reservation_id, customer_id, status, total_amount, currency)
                        VALUES (:id, :orderNumber, :reservation, :customer, :status, CAST(:total AS numeric), :currency)
                        """)
                .param("id", id)
                .param("orderNumber", orderNumber)
                .param("reservation", reservation)
                .param("customer", customer)
                .param("status", status)
                .param("total", total)
                .param("currency", currency)
                .update();
        return id;
    }

    private void insertItem(UUID order, UUID product, int quantity, String unitPrice, String lineTotal) {
        jdbcClient.sql("""
                        INSERT INTO order_items (id, order_id, product_id, quantity, unit_price, line_total)
                        VALUES (:id, :order, :product, :quantity, CAST(:unitPrice AS numeric), CAST(:lineTotal AS numeric))
                        """)
                .param("id", UUID.randomUUID())
                .param("order", order)
                .param("product", product)
                .param("quantity", quantity)
                .param("unitPrice", unitPrice)
                .param("lineTotal", lineTotal)
                .update();
    }

    private OffsetDateTime updatedAt(UUID order) {
        return jdbcClient.sql("SELECT updated_at FROM orders WHERE id = :id")
                .param("id", order).query(OffsetDateTime.class).single();
    }

    private static void assertViolates(String constraint, Runnable statement) {
        assertThatThrownBy(statement::run)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }
}
