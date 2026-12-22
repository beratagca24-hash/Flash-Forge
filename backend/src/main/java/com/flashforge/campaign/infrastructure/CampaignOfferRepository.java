package com.flashforge.campaign.infrastructure;

import java.math.BigDecimal;
import java.sql.Types;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.flashforge.campaign.domain.CampaignOffer;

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
