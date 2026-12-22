package com.flashforge.campaign.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.flashforge.campaign.domain.Campaign;
import com.flashforge.campaign.domain.CampaignOffer;
import com.flashforge.campaign.infrastructure.CampaignOfferRepository;
import com.flashforge.campaign.infrastructure.CampaignRepository;
import com.flashforge.catalog.application.ProductPrices;
import com.flashforge.shared.error.InvalidRequestException;
import com.flashforge.shared.time.DatabaseClock;

/**
 * Q-06 at the use case: with {@code flashforge.campaign.customer-limit.enabled = false} a filled limit is refused
 * and nothing is written. The application runs with the feature on since CAM-003, so the API tests
 * ({@code CampaignOfferIT}) cover the enabled side; the mapping of {@link InvalidRequestException} to
 * {@code 400 VALIDATION_FAILED} is the same for both.
 */
class CampaignOfferAdministrationTest {

    private static final UUID CAMPAIGN = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID PRODUCT = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");

    private final CampaignRepository campaigns = mock(CampaignRepository.class);
    private final CampaignOfferRepository offers = mock(CampaignOfferRepository.class);
    private final ProductPrices productPrices = mock(ProductPrices.class);
    private final DatabaseClock clock = mock(DatabaseClock.class);

    @ParameterizedTest
    @ValueSource(ints = {1, 0, -1})
    void q06AFilledLimitIsRefusedWhileTheFeatureIsDisabled(int limit) {
        CampaignOfferAdministration administration = administration(false);

        assertThatThrownBy(() -> administration.put(CAMPAIGN, PRODUCT, new BigDecimal("50"), limit))
                .isInstanceOf(InvalidRequestException.class);
        verify(offers, never()).put(any());
    }

    @Test
    void withoutALimitTheOfferIsWrittenWhileTheFeatureIsDisabled() {
        CampaignOffer offer = administration(false).put(CAMPAIGN, PRODUCT, new BigDecimal("50"), null);

        assertThat(offer.maxQuantityPerCustomer()).isNull();
        verify(offers).put(offer);
    }

    @Test
    void aPositiveLimitIsWrittenWhileTheFeatureIsEnabled() {
        CampaignOffer offer = administration(true).put(CAMPAIGN, PRODUCT, new BigDecimal("50"), 3);

        assertThat(offer.maxQuantityPerCustomer()).isEqualTo(3);
        verify(offers).put(offer);
    }

    private CampaignOfferAdministration administration(boolean customerLimitEnabled) {
        Campaign draft = Campaign.draft("Campaign", NOW.plus(1, ChronoUnit.HOURS), NOW.plus(2, ChronoUnit.HOURS));
        when(campaigns.findForUpdate(CAMPAIGN)).thenReturn(Optional.of(draft));
        when(clock.now()).thenReturn(NOW);
        when(productPrices.lockUnitPrice(PRODUCT)).thenReturn(new BigDecimal("100.00"));
        return new CampaignOfferAdministration(campaigns, offers, productPrices, clock, customerLimitEnabled);
    }
}
