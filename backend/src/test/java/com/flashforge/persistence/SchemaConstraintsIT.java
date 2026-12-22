package com.flashforge.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;

import com.flashforge.support.PostgresIntegrationTest;

/**
 * The database enforces its own invariants (DB-003, DB-004); these hold even for writes that bypass the
 * application. Each case asserts the specific named constraint, so a different failure cannot make the
 * test pass by accident.
 */
class SchemaConstraintsIT extends PostgresIntegrationTest {

    // --- inventory (DB-004) ------------------------------------------------------------------------

    @Test
    void inventoryRejectsNegativeOnHandQuantity() {
        UUID productId = testData.createProduct();

        assertViolates("ck_inventory_on_hand_non_negative", () -> insertInventory(productId, -1, 0));
    }

    @Test
    void inventoryRejectsNegativeReservedQuantity() {
        UUID productId = testData.createProduct();

        assertViolates("ck_inventory_reserved_non_negative", () -> insertInventory(productId, 10, -1));
    }

    @Test
    void inventoryRejectsReservedAboveOnHandOnInsert() {
        UUID productId = testData.createProduct();

        assertViolates("ck_inventory_reserved_within_on_hand", () -> insertInventory(productId, 5, 6));
    }

    /** A direct UPDATE bypassing the conditional reservation SQL is still stopped by the database. */
    @Test
    void inventoryRejectsUnconditionalUpdateThatWouldOversell() {
        UUID productId = testData.createProductWithStock(5, 5);

        assertViolates("ck_inventory_reserved_within_on_hand", () -> jdbcClient
                .sql("UPDATE inventory SET reserved_quantity = reserved_quantity + 1 WHERE product_id = :id")
                .param("id", productId)
                .update());
    }

    /** Reducing on-hand stock below what is already reserved is rejected (basis of INVENTORY_ADJUSTMENT_CONFLICT). */
    @Test
    void inventoryRejectsOnHandBelowReserved() {
        UUID productId = testData.createProductWithStock(10, 8);

        assertViolates("ck_inventory_reserved_within_on_hand", () -> jdbcClient
                .sql("UPDATE inventory SET on_hand_quantity = 7 WHERE product_id = :id")
                .param("id", productId)
                .update());
    }

    @Test
    void inventoryRequiresAnExistingProduct() {
        assertViolates("fk_inventory_product", () -> insertInventory(UUID.randomUUID(), 1, 0));
    }

    @Test
    void inventoryAllowsOnlyOneRowPerProduct() {
        UUID productId = testData.createProductWithStock(1);

        assertViolates("pk_inventory", () -> insertInventory(productId, 1, 0));
    }

    @Test
    void productWithInventoryCannotBeDeleted() {
        UUID productId = testData.createProductWithStock(1);

        assertViolates("fk_inventory_product", () -> jdbcClient
                .sql("DELETE FROM products WHERE id = :id").param("id", productId).update());
    }

    /** DB-004 acceptance: no optimistic-locking version column (ADR-011). */
    @Test
    void inventoryHasExactlyTheDocumentedColumns() {
        List<String> columns = jdbcClient.sql("""
                        SELECT column_name
                          FROM information_schema.columns
                         WHERE table_schema = 'flashforge' AND table_name = 'inventory'
                         ORDER BY ordinal_position
                        """)
                .query(String.class)
                .list();

        assertThat(columns).containsExactly("product_id", "on_hand_quantity", "reserved_quantity", "updated_at");
    }

    // --- products (DB-003) -------------------------------------------------------------------------

    @Test
    void productsRejectNegativeUnitPrice() {
        assertViolates("ck_products_unit_price_non_negative", () -> insertProduct("SKU-NEG", "-0.01", "TRY", "ACTIVE"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"try", "TR1", "TR "})
    void productsRejectNonIso4217Currency(String currency) {
        assertViolates("ck_products_currency_iso4217", () -> insertProduct("SKU-CUR", "1.00", currency, "ACTIVE"));
    }

    @Test
    void productsRejectUnknownStatus() {
        assertViolates("ck_products_status", () -> insertProduct("SKU-STATUS", "1.00", "TRY", "DELETED"));
    }

    @Test
    void productsRejectDuplicateSku() {
        insertProduct("SKU-DUP", "1.00", "TRY", "ACTIVE");

        assertViolates("uq_products_sku", () -> insertProduct("SKU-DUP", "2.00", "TRY", "ACTIVE"));
    }

    // --- campaigns and campaign_products (DB-003) --------------------------------------------------

    @Test
    void campaignsRejectEndNotAfterStart() {
        assertViolates("ck_campaigns_time_range", () -> jdbcClient.sql("""
                        INSERT INTO campaigns (id, name, starts_at, ends_at, status)
                        VALUES (:id, 'Bad range', clock_timestamp(), clock_timestamp() - interval '1 second', 'DRAFT')
                        """)
                .param("id", UUID.randomUUID())
                .update());
    }

    @Test
    void campaignsRejectStatusOutsideDraftPublishedEnded() {
        assertViolates("ck_campaigns_status", () -> jdbcClient.sql("""
                        INSERT INTO campaigns (id, name, starts_at, ends_at, status)
                        VALUES (:id, 'Cancelled', clock_timestamp(), clock_timestamp() + interval '1 day', 'CANCELLED')
                        """)
                .param("id", UUID.randomUUID())
                .update());
    }

    /** Q-05 (database part): a per-customer limit must be NULL or positive. */
    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void campaignProductsRejectNonPositiveCustomerLimit(int limit) {
        UUID campaignId = testData.createDraftCampaign();
        UUID productId = testData.createProduct();

        assertViolates("ck_campaign_products_max_quantity_positive",
                () -> insertCampaignProduct(campaignId, productId, "10.00", limit));
    }

    @Test
    void campaignProductsAcceptNullCustomerLimitMeaningUnlimited() {
        UUID campaignId = testData.createDraftCampaign();
        UUID productId = testData.createProduct();

        assertThatCode(() -> insertCampaignProduct(campaignId, productId, "10.00", null)).doesNotThrowAnyException();
    }

    /** C-10 (database part): V10 tightened V2's {@code >= 0} to {@code > 0}. */
    @ParameterizedTest
    @ValueSource(strings = {"0.00", "-1.00"})
    void campaignProductsRejectNonPositiveSalePrice(String salePrice) {
        UUID campaignId = testData.createDraftCampaign();
        UUID productId = testData.createProduct();

        assertViolates("ck_campaign_products_sale_price_positive",
                () -> insertCampaignProduct(campaignId, productId, salePrice, null));
    }

    @Test
    void campaignProductsRequireExistingCampaignAndProduct() {
        UUID productId = testData.createProduct();
        UUID campaignId = testData.createDraftCampaign();

        assertViolates("fk_campaign_products_campaign",
                () -> insertCampaignProduct(UUID.randomUUID(), productId, "1.00", null));
        assertViolates("fk_campaign_products_product",
                () -> insertCampaignProduct(campaignId, UUID.randomUUID(), "1.00", null));
    }

    // --- helpers -----------------------------------------------------------------------------------

    private static void assertViolates(String constraintName, Runnable statement) {
        assertThatThrownBy(statement::run)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraintName);
    }

    private void insertInventory(UUID productId, long onHand, long reserved) {
        jdbcClient.sql("""
                        INSERT INTO inventory (product_id, on_hand_quantity, reserved_quantity)
                        VALUES (:productId, :onHand, :reserved)
                        """)
                .param("productId", productId)
                .param("onHand", onHand)
                .param("reserved", reserved)
                .update();
    }

    private void insertProduct(String sku, String unitPrice, String currency, String status) {
        jdbcClient.sql("""
                        INSERT INTO products (id, sku, name, unit_price, currency, status)
                        VALUES (:id, :sku, 'Constraint test', CAST(:unitPrice AS NUMERIC), :currency, :status)
                        """)
                .param("id", UUID.randomUUID())
                .param("sku", sku)
                .param("unitPrice", unitPrice)
                .param("currency", currency)
                .param("status", status)
                .update();
    }

    private void insertCampaignProduct(UUID campaignId, UUID productId, String salePrice, Integer maxPerCustomer) {
        jdbcClient.sql("""
                        INSERT INTO campaign_products (campaign_id, product_id, sale_price, max_quantity_per_customer)
                        VALUES (:campaignId, :productId, CAST(:salePrice AS NUMERIC), :maxPerCustomer)
                        """)
                .param("campaignId", campaignId)
                .param("productId", productId)
                .param("salePrice", salePrice)
                .param("maxPerCustomer", maxPerCustomer, java.sql.Types.INTEGER)
                .update();
    }
}
