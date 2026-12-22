package com.flashforge.campaign.infrastructure;

import java.math.BigDecimal;
import java.sql.Types;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.flashforge.campaign.domain.CampaignOffer;
import com.flashforge.campaign.domain.SaleTerms;

/** JDBC access to {@code campaign_products}, read together with their campaign. */
@Repository
public class CampaignOfferRepository {

    private final JdbcClient jdbcClient;

    public CampaignOfferRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /** A campaign has not ended while it is not {@code ENDED} and its end lies ahead on the database clock. */
    public Optional<BigDecimal> highestSalePriceInOpenCampaigns(UUID productId) {
        // max() over no rows is one NULL row; optional() treats it as empty.
        return jdbcClient.sql("""
                        SELECT max(cp.sale_price)
                          FROM campaign_products cp
                          JOIN campaigns c ON c.id = cp.campaign_id
                         WHERE cp.product_id = :productId
                           AND c.status <> 'ENDED'
                           AND c.ends_at > clock_timestamp()
                        """)
                .param("productId", productId)
                .query(BigDecimal.class)
                .optional();
    }

    /**
     * The campaign's state and the product's sale price and per-customer limit in it, without locks. The clock is
     * read once, so both ends of the time range are compared with the same instant.
     */
    public Optional<SaleTerms> saleTerms(UUID campaignId, UUID productId) {
        return jdbcClient.sql("""
                        SELECT c.status = 'DRAFT' AS draft,
                               (c.status = 'PUBLISHED' AND c.starts_at <= db.now AND db.now < c.ends_at) AS open,
                               cp.sale_price, cp.max_quantity_per_customer
                          FROM campaigns c
                         CROSS JOIN (SELECT clock_timestamp() AS now) AS db
                          LEFT JOIN campaign_products cp ON cp.campaign_id = c.id AND cp.product_id = :productId
                         WHERE c.id = :campaignId
                        """)
                .param("campaignId", campaignId)
                .param("productId", productId)
                .query((rs, rowNum) -> new SaleTerms(rs.getBoolean("draft"), rs.getBoolean("open"),
                        rs.getBigDecimal("sale_price"), rs.getObject("max_quantity_per_customer", Integer.class)))
                .optional();
    }

    /** Adds the product to the campaign or replaces its terms; joins the caller's transaction. */
    public void put(CampaignOffer offer) {
        jdbcClient.sql("""
                        INSERT INTO campaign_products (campaign_id, product_id, sale_price, max_quantity_per_customer)
                        VALUES (:campaignId, :productId, :salePrice, :maxQuantityPerCustomer)
                        ON CONFLICT (campaign_id, product_id) DO UPDATE
                           SET sale_price = EXCLUDED.sale_price,
                               max_quantity_per_customer = EXCLUDED.max_quantity_per_customer
                        """)
                .param("campaignId", offer.campaignId())
                .param("productId", offer.productId())
                .param("salePrice", offer.salePrice())
                .param("maxQuantityPerCustomer", offer.maxQuantityPerCustomer(), Types.INTEGER)
                .update();
    }
}
