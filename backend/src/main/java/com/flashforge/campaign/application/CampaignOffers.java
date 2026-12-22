package com.flashforge.campaign.application;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.flashforge.campaign.infrastructure.CampaignOfferRepository;

/** What other modules may ask about campaign offers. */
@Service
public class CampaignOffers {

    private final CampaignOfferRepository repository;

    public CampaignOffers(CampaignOfferRepository repository) {
        this.repository = repository;
    }

    /** The highest sale price of the product in a campaign that has not ended, if any. */
    public Optional<BigDecimal> highestSalePriceInOpenCampaigns(UUID productId) {
        return repository.highestSalePriceInOpenCampaigns(productId);
    }
}
