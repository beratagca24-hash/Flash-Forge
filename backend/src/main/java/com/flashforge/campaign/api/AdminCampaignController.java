package com.flashforge.campaign.api;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.flashforge.campaign.application.CampaignAdministration;
import com.flashforge.campaign.application.CampaignAdministration.CampaignView;
import com.flashforge.campaign.application.CampaignOfferAdministration;
import com.flashforge.campaign.domain.CampaignOffer;
import com.flashforge.shared.transaction.TransientDbRetryExecutor;

/** Campaign endpoints of the admin API ({@code ApiSpecification.md} §5): lifecycle and product terms. */
@RestController
@RequestMapping("/api/v1/admin/campaigns")
class AdminCampaignController {

    private final CampaignAdministration administration;
    private final CampaignOfferAdministration offerAdministration;
    private final TransientDbRetryExecutor retryExecutor;

    AdminCampaignController(CampaignAdministration administration, CampaignOfferAdministration offerAdministration,
            TransientDbRetryExecutor retryExecutor) {
        this.administration = administration;
        this.offerAdministration = offerAdministration;
        this.retryExecutor = retryExecutor;
    }

    @PostMapping
    ResponseEntity<CampaignView> create(@RequestBody CampaignRequest request) {
        CampaignView campaign = retryExecutor.call(
                () -> administration.create(request.name(), request.startsAt(), request.endsAt()));
        return ResponseEntity.created(URI.create("/api/v1/admin/campaigns/" + campaign.id())).body(campaign);
    }

    @PatchMapping("/{campaignId}")
    CampaignView edit(@PathVariable UUID campaignId, @RequestBody CampaignRequest request) {
        return retryExecutor.call(
                () -> administration.edit(campaignId, request.name(), request.startsAt(), request.endsAt()));
    }

    @PostMapping("/{campaignId}/publish")
    CampaignView publish(@PathVariable UUID campaignId) {
        return retryExecutor.call(() -> administration.publish(campaignId));
    }

    @PostMapping("/{campaignId}/end")
    CampaignView end(@PathVariable UUID campaignId) {
        return retryExecutor.call(() -> administration.end(campaignId));
    }

    /** Adds the product to the campaign or replaces its price and limit (CAM-002). */
    @PutMapping("/{campaignId}/products/{productId}")
    OfferResponse putProduct(@PathVariable UUID campaignId, @PathVariable UUID productId,
            @RequestBody OfferRequest request) {
        CampaignOffer offer = retryExecutor.call(() -> offerAdministration.put(campaignId, productId,
                request.salePrice(), request.maxQuantityPerCustomer()));
        return new OfferResponse(offer.campaignId(), offer.productId(), offer.salePrice(),
                offer.maxQuantityPerCustomer());
    }

    record OfferRequest(BigDecimal salePrice, Integer maxQuantityPerCustomer) {
    }

    /** {@code salePrice} is a string, as all money amounts are ({@code "899.90"}). */
    record OfferResponse(UUID campaignId, UUID productId,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal salePrice, Integer maxQuantityPerCustomer) {
    }

    /** Times are ISO-8601 instants, such as {@code 2026-12-24T09:00:00Z}. */
    record CampaignRequest(String name, Instant startsAt, Instant endsAt) {
    }
}
