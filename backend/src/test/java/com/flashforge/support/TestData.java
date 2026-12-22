package com.flashforge.support;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Inserts test fixtures directly with SQL. Product creation as a use case (CAT-001) is not built yet;
 * fixtures mirror what it will write: one product row and its inventory row.
 */
public class TestData {

    private static final BigDecimal DEFAULT_PRICE = new BigDecimal("199.90");
    private static final String DEFAULT_CURRENCY = "TRY";

    private static final PasswordEncoder PASSWORD_ENCODER = PasswordEncoderFactories.createDelegatingPasswordEncoder();

    private final JdbcClient jdbcClient;

    public TestData(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public UUID createUser() {
        UUID userId = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO users (id, email, password_hash, display_name, role)
                        VALUES (:id, :email, '{noop}x', 'Test user', 'CUSTOMER')
                        """)
                .param("id", userId)
                .param("email", userId + "@example.test")
                .update();
        return userId;
    }

    public UUID createUser(String email, String role, String rawPassword) {
        UUID userId = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO users (id, email, password_hash, display_name, role)
                        VALUES (:id, :email, :hash, 'Test user', :role)
                        """)
                .param("id", userId)
                .param("email", email)
                .param("hash", PASSWORD_ENCODER.encode(rawPassword))
                .param("role", role)
                .update();
        return userId;
    }

    /**
     * Inserts {@code count} customers in one statement, with the e-mails {@code emailPrefix-1@example.test} …
     * {@code emailPrefix-count@example.test} and one shared password. The hash is a real {@code {bcrypt}} hash at
     * the lowest cost (4), computed once: logging in a thousand customers then costs milliseconds, not minutes.
     * Login checks the hash as usual; only its cost differs from production.
     *
     * @return the e-mails, in order
     */
    public List<String> createCustomers(String emailPrefix, int count, String rawPassword) {
        String hash = "{bcrypt}" + new BCryptPasswordEncoder(4).encode(rawPassword);
        jdbcClient.sql("""
                        INSERT INTO users (id, email, password_hash, display_name, role)
                        SELECT gen_random_uuid(), :prefix || '-' || n || '@example.test', :hash, 'Test user', 'CUSTOMER'
                          FROM generate_series(1, :count) AS n
                        """)
                .param("prefix", emailPrefix)
                .param("hash", hash)
                .param("count", count)
                .update();
        return IntStream.rangeClosed(1, count).mapToObj(n -> emailPrefix + "-" + n + "@example.test").toList();
    }

    public UUID createProduct() {
        UUID productId = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO products (id, sku, name, unit_price, currency, status)
                        VALUES (:id, :sku, :name, :unitPrice, :currency, 'ACTIVE')
                        """)
                .param("id", productId)
                .param("sku", "SKU-" + productId)
                .param("name", "Test product " + productId)
                .param("unitPrice", DEFAULT_PRICE)
                .param("currency", DEFAULT_CURRENCY)
                .update();
        return productId;
    }

    public UUID createProductWithStock(long onHandQuantity) {
        return createProductWithStock(onHandQuantity, 0);
    }

    public UUID createProductWithStock(long onHandQuantity, long reservedQuantity) {
        UUID productId = createProduct();
        jdbcClient.sql("""
                        INSERT INTO inventory (product_id, on_hand_quantity, reserved_quantity)
                        VALUES (:productId, :onHand, :reserved)
                        """)
                .param("productId", productId)
                .param("onHand", onHandQuantity)
                .param("reserved", reservedQuantity)
                .update();
        return productId;
    }

    /**
     * A published campaign open for reservations on the database clock (started an hour ago, ends in an hour)
     * with the product at {@code salePrice}.
     */
    public UUID createActiveCampaign(UUID productId, BigDecimal salePrice) {
        UUID campaignId = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO campaigns (id, name, starts_at, ends_at, status)
                        VALUES (:id, 'Active campaign', clock_timestamp() - interval '1 hour',
                                clock_timestamp() + interval '1 hour', 'PUBLISHED')
                        """)
                .param("id", campaignId)
                .update();
        addToCampaign(campaignId, productId, salePrice);
        return campaignId;
    }

    public void addToCampaign(UUID campaignId, UUID productId, BigDecimal salePrice) {
        jdbcClient.sql("""
                        INSERT INTO campaign_products (campaign_id, product_id, sale_price)
                        VALUES (:campaignId, :productId, :salePrice)
                        """)
                .param("campaignId", campaignId)
                .param("productId", productId)
                .param("salePrice", salePrice)
                .update();
    }

    /** Sets the product's per-customer limit in the campaign (CAM-003); {@code null} removes it. */
    public void setCustomerLimit(UUID campaignId, UUID productId, Integer limit) {
        jdbcClient.sql("""
                        UPDATE campaign_products SET max_quantity_per_customer = :limit
                         WHERE campaign_id = :campaignId AND product_id = :productId
                        """)
                .param("limit", limit, java.sql.Types.INTEGER)
                .param("campaignId", campaignId)
                .param("productId", productId)
                .update();
    }

    /**
     * Adds {@code quantity} to the customer's quota row, as T1 does (CAM-003): for fixtures that insert a holding
     * reservation directly, so that invariant 6 holds and its release (T3, T5, T7) finds the quantity.
     */
    public void holdQuota(UUID campaignId, UUID productId, UUID customerId, int quantity) {
        jdbcClient.sql("""
                        INSERT INTO customer_campaign_quotas AS q (campaign_id, product_id, customer_id, held_quantity)
                        VALUES (:campaignId, :productId, :customerId, :quantity)
                        ON CONFLICT (campaign_id, product_id, customer_id)
                        DO UPDATE SET held_quantity = q.held_quantity + EXCLUDED.held_quantity
                        """)
                .param("campaignId", campaignId)
                .param("productId", productId)
                .param("customerId", customerId)
                .param("quantity", quantity)
                .update();
    }

    public UUID createDraftCampaign() {
        UUID campaignId = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO campaigns (id, name, starts_at, ends_at, status)
                        VALUES (:id, 'Test campaign', clock_timestamp(), clock_timestamp() + interval '1 day', 'DRAFT')
                        """)
                .param("id", campaignId)
                .update();
        return campaignId;
    }
}
