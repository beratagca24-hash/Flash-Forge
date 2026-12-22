package com.flashforge.campaign.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

import com.flashforge.shared.error.InvalidRequestException;

/**
 * A product's terms in a campaign ({@code campaign_products}): the sale price and the optional per-customer
 * limit. The campaign keeps no stock of its own.
 */
public record CampaignOffer(UUID campaignId, UUID productId, BigDecimal salePrice, Integer maxQuantityPerCustomer) {

    private static final int MAX_SCALE = 2;
    private static final int MAX_INTEGER_DIGITS = 10;

    /**
     * Checks the rules: {@code 0 < salePrice <= unitPrice}, at most 2 decimal places and 10 integer digits; a
     * limit must be {@code > 0} and is accepted only while the per-customer limit is enabled (CAM-003).
     *
     * @param unitPrice the product's unit price, read with the product row locked
     * @throws InvalidRequestException if a value breaks a rule
     */
    public static CampaignOffer of(UUID campaignId, UUID productId, BigDecimal salePrice,
            Integer maxQuantityPerCustomer, BigDecimal unitPrice, boolean customerLimitEnabled) {
        BigDecimal price = requireSalePrice(salePrice);
        if (price.compareTo(unitPrice) > 0) {
            throw new InvalidRequestException("salePrice must not be above the product's unitPrice");
        }
        if (maxQuantityPerCustomer != null) {
            if (!customerLimitEnabled) {
                throw new InvalidRequestException(
                        "maxQuantityPerCustomer is not accepted while the per-customer limit is disabled");
            }
            if (maxQuantityPerCustomer <= 0) {
                throw new InvalidRequestException("maxQuantityPerCustomer must be greater than 0");
            }
        }
        return new CampaignOffer(campaignId, productId, price, maxQuantityPerCustomer);
    }

    private static BigDecimal requireSalePrice(BigDecimal value) {
        if (value == null) {
            throw new InvalidRequestException("salePrice is required");
        }
        if (value.signum() <= 0) {
            throw new InvalidRequestException("salePrice must be greater than 0");
        }
        BigDecimal stripped = value.stripTrailingZeros();
        if (stripped.scale() > MAX_SCALE) {
            throw new InvalidRequestException("salePrice must have at most " + MAX_SCALE + " decimal places");
        }
        if (stripped.precision() - stripped.scale() > MAX_INTEGER_DIGITS) {
            throw new InvalidRequestException("salePrice must have at most " + MAX_INTEGER_DIGITS + " integer digits");
        }
        return value.setScale(MAX_SCALE, RoundingMode.UNNECESSARY);
    }
}
