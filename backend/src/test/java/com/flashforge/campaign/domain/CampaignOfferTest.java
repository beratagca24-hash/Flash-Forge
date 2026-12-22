package com.flashforge.campaign.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.flashforge.shared.error.InvalidRequestException;

class CampaignOfferTest {

    private static final UUID CAMPAIGN = UUID.randomUUID();
    private static final UUID PRODUCT = UUID.randomUUID();
    private static final BigDecimal UNIT_PRICE = new BigDecimal("100.00");

    /** C-10 and C-11 (application part). */
    @ParameterizedTest
    @ValueSource(strings = {"0", "-0.01", "100.01", "1.001", "12345678901"})
    void rejectsASalePriceOutsideTheRules(String salePrice) {
        assertThatThrownBy(() -> offer(new BigDecimal(salePrice), null, false))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void acceptsASalePriceEqualToTheUnitPriceAndNormalizesItsScale() {
        assertThat(offer(new BigDecimal("100"), null, false).salePrice()).isEqualTo(new BigDecimal("100.00"));
        assertThat(offer(new BigDecimal("0.01"), null, false).salePrice()).isEqualTo(new BigDecimal("0.01"));
        assertThat(offer(new BigDecimal("1.500"), null, false).salePrice()).isEqualTo(new BigDecimal("1.50"));
    }

    @Test
    void aMissingSalePriceIsRejected() {
        assertThatThrownBy(() -> offer(null, null, false)).isInstanceOf(InvalidRequestException.class);
    }

    /** Q-06: while the feature is off, any filled limit is rejected. */
    @ParameterizedTest
    @ValueSource(ints = {1, 0, -1})
    void aFilledLimitIsRejectedWhileTheFeatureIsDisabled(int limit) {
        assertThatThrownBy(() -> offer(new BigDecimal("50"), limit, false))
                .isInstanceOf(InvalidRequestException.class);
    }

    /** Q-05 (application part), for when CAM-003 turns the feature on. */
    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void aNonPositiveLimitIsRejectedWhileTheFeatureIsEnabled(int limit) {
        assertThatThrownBy(() -> offer(new BigDecimal("50"), limit, true))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void aPositiveLimitIsAcceptedWhileTheFeatureIsEnabled() {
        assertThat(offer(new BigDecimal("50"), 2, true).maxQuantityPerCustomer()).isEqualTo(2);
        assertThat(offer(new BigDecimal("50"), null, true).maxQuantityPerCustomer()).isNull();
    }

    private static CampaignOffer offer(BigDecimal salePrice, Integer limit, boolean limitEnabled) {
        return CampaignOffer.of(CAMPAIGN, PRODUCT, salePrice, limit, UNIT_PRICE, limitEnabled);
    }
}
