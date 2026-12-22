package com.flashforge.reservation.domain;

import java.util.UUID;

import com.flashforge.shared.error.BusinessException;
import com.flashforge.shared.error.ErrorCode;

/** The product is not on sale in the campaign: it is not in the campaign, or it is not {@code ACTIVE}. */
public final class ProductNotInCampaignException extends BusinessException {

    public ProductNotInCampaignException(UUID campaignId, UUID productId) {
        super(ErrorCode.PRODUCT_NOT_IN_CAMPAIGN,
                "Product " + productId + " is not on sale in campaign " + campaignId + ".");
    }
}
