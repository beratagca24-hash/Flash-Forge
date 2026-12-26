package com.flashforge.campaign.application;

import java.time.Instant;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.flashforge.campaign.domain.Campaign;
import com.flashforge.campaign.domain.CampaignNotFoundException;
import com.flashforge.campaign.domain.CampaignStatus;
import com.flashforge.campaign.domain.EffectiveStatus;
import com.flashforge.campaign.infrastructure.CampaignRepository;
import com.flashforge.identity.application.CurrentUser;
import com.flashforge.operations.application.AuditLog;
import com.flashforge.shared.time.DatabaseClock;
import com.flashforge.shared.transaction.CommandTransaction;

/** Admin use cases for the campaign lifecycle (CAM-001). */
@Service
public class CampaignAdministration {

    private final CampaignRepository campaigns;
    private final AuditLog auditLog;
    private final CurrentUser currentUser;
    private final DatabaseClock clock;

    public CampaignAdministration(CampaignRepository campaigns, AuditLog auditLog, CurrentUser currentUser,
            DatabaseClock clock) {
        this.campaigns = campaigns;
        this.auditLog = auditLog;
        this.currentUser = currentUser;
        this.clock = clock;
    }

    @CommandTransaction
    public CampaignView create(String name, Instant startsAt, Instant endsAt) {
        Campaign campaign = Campaign.draft(name, startsAt, endsAt);
        campaigns.add(campaign);
        return view(campaign);
    }

    @CommandTransaction
    public CampaignView edit(UUID campaignId, String name, Instant startsAt, Instant endsAt) {
        Campaign campaign = lock(campaignId);
        campaign.edit(name, startsAt, endsAt);
        campaigns.flush();
        return view(campaign);
    }

    @CommandTransaction
    public CampaignView publish(UUID campaignId) {
        Campaign campaign = lock(campaignId);
        campaign.publish(campaigns.hasProducts(campaignId));
        campaigns.flush();
        return view(campaign);
    }

    /** Ends the campaign and writes the {@code CAMPAIGN_ENDED} audit entry in the same transaction. */
    @CommandTransaction
    public CampaignView end(UUID campaignId) {
        Campaign campaign = lock(campaignId);
        CampaignStatus previous = campaign.status();
        campaign.end();
        campaigns.flush();
        auditLog.record(currentUser.require().id(), "CAMPAIGN_ENDED", "CAMPAIGN", campaignId, null,
                "{\"previousStatus\":\"" + previous.name() + "\"}");
        return view(campaign);
    }

    /**
     * The campaign in any status, drafts included (the storefront never shows a draft, C-05); the effective status
     * comes from the database clock (ADR-009). No lock is taken.
     */
    @Transactional(readOnly = true)
    public CampaignView find(UUID campaignId) {
        return view(campaigns.find(campaignId).orElseThrow(() -> new CampaignNotFoundException(campaignId)));
    }

    private Campaign lock(UUID campaignId) {
        return campaigns.findForUpdate(campaignId).orElseThrow(() -> new CampaignNotFoundException(campaignId));
    }

    private CampaignView view(Campaign campaign) {
        return new CampaignView(campaign.id(), campaign.name(), campaign.startsAt(), campaign.endsAt(),
                campaign.status(), campaign.effectiveStatus(clock.now()));
    }

    public record CampaignView(UUID id, String name, Instant startsAt, Instant endsAt, CampaignStatus status,
            EffectiveStatus effectiveStatus) {
    }
}
