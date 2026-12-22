package com.flashforge.campaign.infrastructure;

import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * JDBC access to {@code customer_campaign_quotas} (CAM-003, {@code DatabaseDesign.md} §3.13). The table is written
 * only through JDBC (ADR-011); no JPA entity maps it. Methods join the caller's transaction.
 */
@Repository
public class CustomerCampaignQuotaRepository {

    /*
     * The conditional atomic upsert of DatabaseDesign.md §3.13. A first reservation inserts the row; the caller has
     * already refused a quantity above the limit, which this INSERT branch does not check. Later reservations take
     * the DO UPDATE branch, whose WHERE clause is the limit: under READ COMMITTED a concurrent upsert of the same
     * customer waits for the row lock (or for the competing insert) and the condition is then evaluated against the
     * committed value, so concurrent requests can never add up beyond the limit ("count, then insert" could).
     * Zero rows affected means the limit would be exceeded.
     */
    private static final String HOLD_WITH_LIMIT_SQL = """
            INSERT INTO customer_campaign_quotas AS q (campaign_id, product_id, customer_id, held_quantity, updated_at)
            VALUES (:campaignId, :productId, :customerId, :quantity, clock_timestamp())
            ON CONFLICT (campaign_id, product_id, customer_id)
            DO UPDATE SET held_quantity = q.held_quantity + EXCLUDED.held_quantity,
                          updated_at = EXCLUDED.updated_at
            WHERE q.held_quantity + EXCLUDED.held_quantity <= :limit
            """;

    /*
     * The same upsert for an offer without a limit: the row is kept up to date all the same, so that a limit set
     * later counts the customer's existing holdings and every release finds its quantity (CAM-003 decision,
     * DatabaseDesign.md §3.13).
     */
    private static final String HOLD_WITHOUT_LIMIT_SQL = """
            INSERT INTO customer_campaign_quotas AS q (campaign_id, product_id, customer_id, held_quantity, updated_at)
            VALUES (:campaignId, :productId, :customerId, :quantity, clock_timestamp())
            ON CONFLICT (campaign_id, product_id, customer_id)
            DO UPDATE SET held_quantity = q.held_quantity + EXCLUDED.held_quantity,
                          updated_at = EXCLUDED.updated_at
            """;

    /*
     * The quota part of T3, T5 and T7: one conditional UPDATE. The guard only keeps the row from going below what
     * it holds; the CHECK (held_quantity >= 0) is the second line of defence.
     */
    private static final String RELEASE_SQL = """
            UPDATE customer_campaign_quotas
               SET held_quantity = held_quantity - :quantity,
                   updated_at = clock_timestamp()
             WHERE campaign_id = :campaignId
               AND product_id = :productId
               AND customer_id = :customerId
               AND held_quantity >= :quantity
            """;

    private final JdbcClient jdbcClient;

    public CustomerCampaignQuotaRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /**
     * Atomically adds {@code quantity} to the customer's holdings of the product in the campaign, creating the row
     * on the first reservation.
     *
     * @param limit the product's per-customer limit in the campaign; {@code null} means no limit
     * @return {@code true} if the row was inserted or updated; {@code false} if the limit would be exceeded
     */
    public boolean tryHold(UUID campaignId, UUID productId, UUID customerId, int quantity, Integer limit) {
        JdbcClient.StatementSpec statement = jdbcClient.sql(limit == null ? HOLD_WITHOUT_LIMIT_SQL : HOLD_WITH_LIMIT_SQL)
                .param("campaignId", campaignId)
                .param("productId", productId)
                .param("customerId", customerId)
                .param("quantity", quantity);
        if (limit != null) {
            statement = statement.param("limit", limit);
        }
        return exactlyOne(statement.update(), "Quota upsert", campaignId, productId);
    }

    /**
     * Atomically gives {@code quantity} back from the customer's holdings.
     *
     * @return {@code true} if the row was updated; {@code false} if there is no row or it holds fewer than
     *     {@code quantity}
     */
    public boolean tryRelease(UUID campaignId, UUID productId, UUID customerId, int quantity) {
        int updatedRows = jdbcClient.sql(RELEASE_SQL)
                .param("campaignId", campaignId)
                .param("productId", productId)
                .param("customerId", customerId)
                .param("quantity", quantity)
                .update();
        return exactlyOne(updatedRows, "Quota release", campaignId, productId);
    }

    private static boolean exactlyOne(int rows, String operation, UUID campaignId, UUID productId) {
        if (rows > 1) {
            // The primary key is the full condition; more than one row means the schema no longer matches.
            throw new IllegalStateException(operation + " affected " + rows + " rows for campaign " + campaignId
                    + " and product " + productId);
        }
        return rows == 1;
    }
}
