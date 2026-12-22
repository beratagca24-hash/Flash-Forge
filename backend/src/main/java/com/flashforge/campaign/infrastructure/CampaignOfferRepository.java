package com.flashforge.campaign.infrastructure;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Reads of {@code campaign_products} together with their campaign. */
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
}
