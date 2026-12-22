package com.flashforge.campaign.application;

import java.math.BigDecimal;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.flashforge.campaign.domain.Campaign;
import com.flashforge.campaign.domain.CampaignNotFoundException;
import com.flashforge.campaign.domain.CampaignOffer;
import com.flashforge.campaign.infrastructure.CampaignOfferRepository;
import com.flashforge.campaign.infrastructure.CampaignRepository;
import com.flashforge.catalog.application.ProductPrices;
import com.flashforge.shared.time.DatabaseClock;
import com.flashforge.shared.transaction.CommandTransaction;

/** Admin use case for a product's price and limit in a campaign (CAM-002). */
@Service
public class CampaignOfferAdministration {

    private final CampaignRepository campaigns;
    private final CampaignOfferRepository offers;
    private final ProductPrices productPrices;
    private final DatabaseClock clock;
    private final boolean customerLimitEnabled;

    public CampaignOfferAdministration(CampaignRepository campaigns, CampaignOfferRepository offers,
            ProductPrices productPrices, DatabaseClock clock,
            @Value("${flashforge.campaign.customer-limit.enabled}") boolean customerLimitEnabled) {
        this.campaigns = campaigns;
        this.offers = offers;
        this.productPrices = productPrices;
        this.clock = clock;
        this.customerLimitEnabled = customerLimitEnabled;
    }

    /**
     * Adds the product to the campaign or replaces its terms. Locks the campaign row, then the product row
     * (always in this order), and compares the prices only after both locks are held.
     */
    @CommandTransaction
    public CampaignOffer put(UUID campaignId, UUID productId, BigDecimal salePrice, Integer maxQuantityPerCustomer) {
        Campaign campaign = campaigns.findForUpdate(campaignId)
                .orElseThrow(() -> new CampaignNotFoundException(campaignId));
        campaign.requireOffersChangeable(clock.now());
        BigDecimal unitPrice = productPrices.lockUnitPrice(productId);
        CampaignOffer offer = CampaignOffer.of(campaignId, productId, salePrice, maxQuantityPerCustomer, unitPrice,
                customerLimitEnabled);
        offers.put(offer);
        return offer;
    }
}
