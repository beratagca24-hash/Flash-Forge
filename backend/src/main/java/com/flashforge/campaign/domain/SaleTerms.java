package com.flashforge.campaign.domain;

import java.math.BigDecimal;

/**
 * What a reservation (T1) needs to know about a campaign and one product in it ({@code Architecture.md} §6.11).
 *
 * @param draft the campaign is still a draft; customers do not see it
 * @param openForReservation {@code status = 'PUBLISHED' AND starts_at <= clock_timestamp() < ends_at}, decided
 *     on the database clock (ADR-009)
 * @param salePrice the product's price in the campaign, {@code null} if the product is not in it
 * @param maxQuantityPerCustomer the product's per-customer limit in the campaign (CAM-003); {@code null} if there
 *     is no limit or the product is not in the campaign
 */
public record SaleTerms(boolean draft, boolean openForReservation, BigDecimal salePrice,
        Integer maxQuantityPerCustomer) {

    public boolean includesProduct() {
        return salePrice != null;
    }
}
