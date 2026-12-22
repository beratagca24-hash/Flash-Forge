package com.flashforge.campaign.domain;

import java.util.UUID;

import com.flashforge.shared.error.BusinessException;
import com.flashforge.shared.error.ErrorCode;

/**
 * The reservation would take the customer above the product's per-customer limit in the campaign
 * ({@code campaign_products.max_quantity_per_customer}, CAM-003). The limit and the customer's holdings are not
 * part of the message.
 */
public final class CustomerLimitExceededException extends BusinessException {

    public CustomerLimitExceededException(UUID campaignId, UUID productId) {
        super(ErrorCode.CUSTOMER_LIMIT_EXCEEDED,
                "The per-customer limit of product " + productId + " in campaign " + campaignId + " would be exceeded.");
    }
}
