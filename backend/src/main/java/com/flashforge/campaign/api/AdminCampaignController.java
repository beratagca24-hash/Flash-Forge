package com.flashforge.campaign.api;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.flashforge.campaign.application.AdminCampaignListItemView;
import com.flashforge.campaign.application.AdminCampaignQueries;
import com.flashforge.campaign.application.CampaignAdministration;
import com.flashforge.campaign.application.CampaignAdministration.CampaignView;
import com.flashforge.campaign.application.CampaignOfferAdministration;
import com.flashforge.campaign.domain.CampaignOffer;
import com.flashforge.campaign.domain.EffectiveStatus;
import com.flashforge.shared.error.ErrorCode;
import com.flashforge.shared.openapi.ApiCreated;
import com.flashforge.shared.openapi.ApiErrors;
import com.flashforge.shared.openapi.ListQuery;
import com.flashforge.shared.query.PageView;
import com.flashforge.shared.transaction.TransientDbRetryExecutor;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;

/** Campaign endpoints of the admin API ({@code ApiSpecification.md} §5): lifecycle and product terms. */
@RestController
@RequestMapping("/api/v1/admin/campaigns")
class AdminCampaignController {

    private final CampaignAdministration administration;
    private final CampaignOfferAdministration offerAdministration;
    private final AdminCampaignQueries queries;
    private final TransientDbRetryExecutor retryExecutor;

    AdminCampaignController(CampaignAdministration administration, CampaignOfferAdministration offerAdministration,
            AdminCampaignQueries queries, TransientDbRetryExecutor retryExecutor) {
        this.administration = administration;
        this.offerAdministration = offerAdministration;
        this.queries = queries;
        this.retryExecutor = retryExecutor;
    }

    @PostMapping
    @ApiCreated(location = "/api/v1/admin/campaigns/{campaignId}")
    ResponseEntity<CampaignView> create(@RequestBody CampaignRequest request) {
        CampaignView campaign = retryExecutor.call(
                () -> administration.create(request.name(), request.startsAt(), request.endsAt()));
        return ResponseEntity.created(URI.create("/api/v1/admin/campaigns/" + campaign.id())).body(campaign);
    }

    /** {@code 200} with one page of the campaigns in every status, drafts and ended ones included. */
    @GetMapping
    @ListQuery(definedBy = AdminCampaignQueries.class)
    @Parameter(name = "effectiveStatus", in = ParameterIn.QUERY,
            schema = @Schema(implementation = EffectiveStatus.class))
    PageView<AdminCampaignListItemView> list(@RequestParam MultiValueMap<String, String> query) {
        return queries.list(query);
    }

    /** {@code 200} with the campaign in any status, drafts included; the target of {@code create}'s Location. */
    @GetMapping("/{campaignId}")
    @ApiErrors(ErrorCode.CAMPAIGN_NOT_FOUND)
    CampaignView get(@PathVariable UUID campaignId) {
        return administration.find(campaignId);
    }

    @PatchMapping("/{campaignId}")
    @ApiErrors({ErrorCode.CAMPAIGN_NOT_FOUND, ErrorCode.CAMPAIGN_INVALID_TRANSITION})
    CampaignView edit(@PathVariable UUID campaignId, @RequestBody CampaignRequest request) {
        return retryExecutor.call(
                () -> administration.edit(campaignId, request.name(), request.startsAt(), request.endsAt()));
    }

    @PostMapping("/{campaignId}/publish")
    @ApiErrors({ErrorCode.CAMPAIGN_NOT_FOUND, ErrorCode.CAMPAIGN_INVALID_TRANSITION})
    CampaignView publish(@PathVariable UUID campaignId) {
        return retryExecutor.call(() -> administration.publish(campaignId));
    }

    @PostMapping("/{campaignId}/end")
    @ApiErrors({ErrorCode.CAMPAIGN_NOT_FOUND, ErrorCode.CAMPAIGN_INVALID_TRANSITION})
    CampaignView end(@PathVariable UUID campaignId) {
        return retryExecutor.call(() -> administration.end(campaignId));
    }

    /** Adds the product to the campaign or replaces its price and limit (CAM-002). */
    @PutMapping("/{campaignId}/products/{productId}")
    @ApiErrors({ErrorCode.CAMPAIGN_NOT_FOUND, ErrorCode.PRODUCT_NOT_FOUND, ErrorCode.CAMPAIGN_INVALID_TRANSITION})
    OfferResponse putProduct(@PathVariable UUID campaignId, @PathVariable UUID productId,
            @RequestBody OfferRequest request) {
        CampaignOffer offer = retryExecutor.call(() -> offerAdministration.put(campaignId, productId,
                request.salePrice(), request.maxQuantityPerCustomer()));
        return new OfferResponse(offer.campaignId(), offer.productId(), offer.salePrice(),
                offer.maxQuantityPerCustomer());
    }

    /** {@code ApiSpecification.md} §5.3. */
    record OfferRequest(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "0 < salePrice <= the product's "
                    + "unitPrice, at most 2 decimal places and 10 integer digits; in the product's currency.")
            BigDecimal salePrice,
            @Schema(minimum = "1", description = "Per-customer limit; null: no limit. Refused while "
                    + "flashforge.campaign.customer-limit.enabled is false.") Integer maxQuantityPerCustomer) {
    }

    /** {@code salePrice} is a string, as all money amounts are ({@code "899.90"}). */
    record OfferResponse(UUID campaignId, UUID productId,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal salePrice, Integer maxQuantityPerCustomer) {
    }

    /** Times are ISO-8601 instants, such as {@code 2026-12-24T09:00:00Z}. */
    record CampaignRequest(
            @Schema(minLength = 1, maxLength = 200, description = "Required on POST; optional on PATCH.") String name,
            @Schema(description = "Required on POST; optional on PATCH. endsAt must be after startsAt.")
            Instant startsAt,
            @Schema(description = "Required on POST; optional on PATCH. endsAt must be after startsAt.")
            Instant endsAt) {
    }
}
