package com.flashforge.campaign.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.flashforge.campaign.domain.EffectiveStatus;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A campaign as customers see it ({@code GET /campaigns/active}, {@code GET /campaigns/{campaignId}},
 * {@code ApiSpecification.md} §4.3, §4.4, CAM-004). No stored status and no other admin field: the status is the
 * effective one, derived from the database clock.
 *
 * @param effectiveStatus {@code SCHEDULED}, {@code ACTIVE} or {@code ENDED}; never {@code DRAFT}
 * @param offers the campaign's products that customers see, by product name
 */
public record StorefrontCampaignView(UUID id, String name, Instant startsAt, Instant endsAt,
        @Schema(allowableValues = {"SCHEDULED", "ACTIVE", "ENDED"}) EffectiveStatus effectiveStatus,
        List<Offer> offers) {

    public StorefrontCampaignView {
        offers = List.copyOf(offers);
    }

    /**
     * One product in the campaign. The regular price ({@code unitPrice}) and the campaign price ({@code salePrice})
     * are separate fields, both strings ({@code "1299.90"}), in the product's {@code currency}. A reservation pays
     * {@code salePrice}, fixed when it is made.
     *
     * @param maxQuantityPerCustomer the per-customer limit in this campaign, {@code null}: no limit
     */
    @Schema(name = "StorefrontCampaignOffer")
    public record Offer(UUID productId, String sku, String name,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal unitPrice,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal salePrice, String currency,
            Integer maxQuantityPerCustomer) {
    }
}
