package com.flashforge.campaign.api;

import java.util.UUID;

import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.flashforge.campaign.application.StorefrontCampaignQueries;
import com.flashforge.campaign.application.StorefrontCampaignView;
import com.flashforge.shared.error.ErrorCode;
import com.flashforge.shared.openapi.ApiErrors;
import com.flashforge.shared.openapi.ListQuery;
import com.flashforge.shared.query.PageView;

/**
 * The storefront campaign views ({@code ApiSpecification.md} §4.3, §4.4, CAM-004). Public:
 * {@code GET /api/v1/campaigns/**} needs no session (SEC-002). A draft campaign is never visible.
 */
@RestController
@RequestMapping("/api/v1/campaigns")
class CampaignController {

    private final StorefrontCampaignQueries queries;

    CampaignController(StorefrontCampaignQueries queries) {
        this.queries = queries;
    }

    /** {@code 200} with one page of the campaigns open for reservations now, each with its products. */
    @GetMapping("/active")
    @ListQuery(definedBy = StorefrontCampaignQueries.class)
    PageView<StorefrontCampaignView> active(@RequestParam MultiValueMap<String, String> query) {
        return queries.active(query);
    }

    /** {@code 200}; an unknown or draft campaign is {@code 404 CAMPAIGN_NOT_FOUND} (C-05). */
    @GetMapping("/{campaignId}")
    @ApiErrors(ErrorCode.CAMPAIGN_NOT_FOUND)
    StorefrontCampaignView get(@PathVariable UUID campaignId) {
        return queries.find(campaignId);
    }
}
