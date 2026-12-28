package com.flashforge.campaign.application;

import java.time.Instant;
import java.util.UUID;

import com.flashforge.campaign.domain.CampaignStatus;
import com.flashforge.campaign.domain.EffectiveStatus;

/** One row of the Admin campaign list ({@code GET /admin/campaigns}): any status, drafts and ended ones included. */
public record AdminCampaignListItemView(UUID id, String name, Instant startsAt, Instant endsAt, CampaignStatus status,
        EffectiveStatus effectiveStatus, Instant createdAt, Instant updatedAt) {
}
