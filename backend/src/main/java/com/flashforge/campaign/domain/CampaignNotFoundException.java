package com.flashforge.campaign.domain;

import java.util.UUID;

import com.flashforge.shared.error.BusinessException;
import com.flashforge.shared.error.ErrorCode;

public final class CampaignNotFoundException extends BusinessException {

    public CampaignNotFoundException(UUID campaignId) {
        super(ErrorCode.CAMPAIGN_NOT_FOUND, "Campaign " + campaignId + " was not found.");
    }
}
