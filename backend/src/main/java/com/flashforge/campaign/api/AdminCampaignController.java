package com.flashforge.campaign.api;

import java.net.URI;
import java.time.Instant;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.flashforge.campaign.application.CampaignAdministration;
import com.flashforge.campaign.application.CampaignAdministration.CampaignView;
import com.flashforge.shared.transaction.TransientDbRetryExecutor;

/** Campaign lifecycle endpoints of the admin API ({@code ApiSpecification.md} §5). */
@RestController
@RequestMapping("/api/v1/admin/campaigns")
class AdminCampaignController {

    private final CampaignAdministration administration;
    private final TransientDbRetryExecutor retryExecutor;

    AdminCampaignController(CampaignAdministration administration, TransientDbRetryExecutor retryExecutor) {
        this.administration = administration;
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

    /** Times are ISO-8601 instants, such as {@code 2026-12-24T09:00:00Z}. */
    record CampaignRequest(String name, Instant startsAt, Instant endsAt) {
    }
}
