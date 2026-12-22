package com.flashforge.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;

import com.flashforge.support.PostgresIntegrationTest;

/** DB-005: the reservation tables enforce their own invariants, including V-10. */
class ReservationSchemaIT extends PostgresIntegrationTest {

    @ParameterizedTest
    @ValueSource(strings = {"ACTIVE", "PAYMENT_PENDING", "CONFIRMED", "EXPIRED", "RELEASED"})
    void acceptsEveryStatusOfTheStateMachine(String status) {
        assertThatCode(() -> insertReservation(testData.createUser(), testData.createDraftCampaign(), status))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"CANCELLED", "PENDING", "active", ""})
    void rejectsAnUnknownStatus(String status) {
        UUID customer = testData.createUser();
        UUID campaign = testData.createDraftCampaign();

        assertViolates("ck_reservations_status", () -> insertReservation(customer, campaign, status));
    }

    @Test
    void rejectsAnUnknownCustomer() {
        UUID campaign = testData.createDraftCampaign();

        assertViolates("fk_reservations_customer", () -> insertReservation(UUID.randomUUID(), campaign, "ACTIVE"));
    }

    @Test
    void rejectsAnUnknownCampaign() {
        UUID customer = testData.createUser();

        assertViolates("fk_reservations_campaign", () -> insertReservation(customer, UUID.randomUUID(), "ACTIVE"));
    }

    @Test
    void requiresCustomerCampaignAndExpiry() {
        assertThatThrownBy(() -> jdbcClient.sql("""
                        INSERT INTO reservations (id, customer_id, campaign_id, status, expires_at)
                        VALUES (:id, NULL, NULL, 'ACTIVE', NULL)
                        """).param("id", UUID.randomUUID()).update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("null value");
    }

    @Test
    void setsUpdatedAtFromTheDatabaseClockOnUpdate() {
        UUID reservation = insertReservation(testData.createUser(), testData.createDraftCampaign(), "ACTIVE");
        var before = jdbcClient.sql("SELECT updated_at FROM reservations WHERE id = :id")
                .param("id", reservation).query(java.time.OffsetDateTime.class).single();

        jdbcClient.sql("UPDATE reservations SET status = 'EXPIRED' WHERE id = :id").param("id", reservation).update();

        var after = jdbcClient.sql("SELECT updated_at FROM reservations WHERE id = :id")
                .param("id", reservation).query(java.time.OffsetDateTime.class).single();
        assertThat(after).isAfter(before);
    }

    @Test
    void anItemSnapshotsQuantityPriceAndCurrency() {
        UUID reservation = insertReservation(testData.createUser(), testData.createDraftCampaign(), "ACTIVE");

        insertItem(reservation, testData.createProduct(), 2, "99.90", "TRY");

        assertThat(jdbcClient.sql("SELECT count(*) FROM reservation_items").query(Long.class).single()).isEqualTo(1);
    }

    /** V-10. */
    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void rejectsANonPositiveQuantity(int quantity) {
        UUID reservation = insertReservation(testData.createUser(), testData.createDraftCampaign(), "ACTIVE");
        UUID product = testData.createProduct();

        assertViolates("ck_reservation_items_quantity_positive",
                () -> insertItem(reservation, product, quantity, "99.90", "TRY"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.00", "-1.00"})
    void rejectsANonPositiveUnitPrice(String unitPrice) {
        UUID reservation = insertReservation(testData.createUser(), testData.createDraftCampaign(), "ACTIVE");
        UUID product = testData.createProduct();

        assertViolates("ck_reservation_items_unit_price_positive",
                () -> insertItem(reservation, product, 1, unitPrice, "TRY"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"try", "TR", "TRYY"})
    void rejectsAMalformedCurrency(String currency) {
        UUID reservation = insertReservation(testData.createUser(), testData.createDraftCampaign(), "ACTIVE");
        UUID product = testData.createProduct();

        assertThatThrownBy(() -> insertItem(reservation, product, 1, "10.00", currency))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void allowsOnlyOneItemPerReservation() {
        UUID reservation = insertReservation(testData.createUser(), testData.createDraftCampaign(), "ACTIVE");
        insertItem(reservation, testData.createProduct(), 1, "10.00", "TRY");
        UUID otherProduct = testData.createProduct();

        assertViolates("uq_reservation_items_reservation",
                () -> insertItem(reservation, otherProduct, 1, "10.00", "TRY"));
    }

    @Test
    void rejectsAnItemOfAnUnknownReservationOrProduct() {
        UUID reservation = insertReservation(testData.createUser(), testData.createDraftCampaign(), "ACTIVE");
        UUID product = testData.createProduct();

        assertViolates("fk_reservation_items_reservation",
                () -> insertItem(UUID.randomUUID(), product, 1, "10.00", "TRY"));
        assertViolates("fk_reservation_items_product",
                () -> insertItem(reservation, UUID.randomUUID(), 1, "10.00", "TRY"));
    }

    @Test
    void doesNotDeleteACustomerOrCampaignWithReservations() {
        UUID customer = testData.createUser();
        UUID campaign = testData.createDraftCampaign();
        insertReservation(customer, campaign, "ACTIVE");

        assertViolates("fk_reservations_customer",
                () -> jdbcClient.sql("DELETE FROM users WHERE id = :id").param("id", customer).update());
        assertViolates("fk_reservations_campaign",
                () -> jdbcClient.sql("DELETE FROM campaigns WHERE id = :id").param("id", campaign).update());
    }

    @Test
    void indexesTheActiveExpiryScanAsAPartialIndex() {
        String definition = jdbcClient.sql("""
                        SELECT indexdef FROM pg_indexes WHERE indexname = 'ix_reservations_active_expires_at'
                        """).query(String.class).single();

        assertThat(definition).contains("(expires_at)").contains("status").contains("ACTIVE");
    }

    private UUID insertReservation(UUID customer, UUID campaign, String status) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO reservations (id, customer_id, campaign_id, status, expires_at)
                        VALUES (:id, :customer, :campaign, :status, clock_timestamp() + interval '10 minutes')
                        """)
                .param("id", id)
                .param("customer", customer)
                .param("campaign", campaign)
                .param("status", status)
                .update();
        return id;
    }

    private void insertItem(UUID reservation, UUID product, int quantity, String unitPrice, String currency) {
        jdbcClient.sql("""
                        INSERT INTO reservation_items (id, reservation_id, product_id, quantity, unit_price, currency)
                        VALUES (:id, :reservation, :product, :quantity, CAST(:unitPrice AS numeric), :currency)
                        """)
                .param("id", UUID.randomUUID())
                .param("reservation", reservation)
                .param("product", product)
                .param("quantity", quantity)
                .param("unitPrice", unitPrice)
                .param("currency", currency)
                .update();
    }

    private void assertViolates(String constraint, Runnable statement) {
        assertThatThrownBy(statement::run)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }
}
