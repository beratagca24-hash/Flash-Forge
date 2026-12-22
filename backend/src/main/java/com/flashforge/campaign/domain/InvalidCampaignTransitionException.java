package com.flashforge.campaign.domain;

import com.flashforge.shared.error.BusinessException;
import com.flashforge.shared.error.ErrorCode;

/** The campaign's status does not allow the requested change ({@code 409 CAMPAIGN_INVALID_TRANSITION}). */
public final class InvalidCampaignTransitionException extends BusinessException {

    public InvalidCampaignTransitionException(String message) {
        super(ErrorCode.CAMPAIGN_INVALID_TRANSITION, message);
    }
}
