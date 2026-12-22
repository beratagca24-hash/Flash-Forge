package com.flashforge.reservation.domain;

import java.util.UUID;

import com.flashforge.shared.error.BusinessException;
import com.flashforge.shared.error.ErrorCode;

/** The campaign is not open for reservations: ended, not yet started or past its end (T1 guard). */
public final class CampaignNotActiveException extends BusinessException {

    public CampaignNotActiveException(UUID campaignId) {
        super(ErrorCode.CAMPAIGN_NOT_ACTIVE, "Campaign " + campaignId + " is not open for reservations.");
    }
}
