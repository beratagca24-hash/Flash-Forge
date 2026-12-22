package com.flashforge.campaign.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.flashforge.campaign.domain.CustomerLimitExceededException;
import com.flashforge.campaign.infrastructure.CustomerCampaignQuotaRepository;
import com.flashforge.shared.error.ErrorCode;

/**
 * The rules around the quota SQL (CAM-003, {@code DatabaseDesign.md} §3.13): a quantity above the limit is refused
 * before the upsert, a refused upsert is {@code CUSTOMER_LIMIT_EXCEEDED}, no limit still keeps the row, and a release
 * that hits no row breaks rule 3. The SQL itself runs against PostgreSQL in {@code CustomerLimitIT}.
 */
class CustomerCampaignQuotasTest {

    private static final UUID CAMPAIGN = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID PRODUCT = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID CUSTOMER = UUID.fromString("00000000-0000-4000-8000-000000000003");

    private final CustomerCampaignQuotaRepository repository = mock(CustomerCampaignQuotaRepository.class);
    private final CustomerCampaignQuotas quotas = new CustomerCampaignQuotas(repository);

    @Test
    void aQuantityAboveTheLimitIsRefusedBeforeTheUpsert() {
        assertThatThrownBy(() -> quotas.hold(CAMPAIGN, PRODUCT, CUSTOMER, 3, 2))
                .isInstanceOfSatisfying(CustomerLimitExceededException.class,
                        exception -> assertThat(exception.errorCode()).isEqualTo(ErrorCode.CUSTOMER_LIMIT_EXCEEDED));
        verifyNoInteractions(repository);
    }

    @Test
    void anUpsertThatChangesNoRowExceedsTheLimit() {
        when(repository.tryHold(CAMPAIGN, PRODUCT, CUSTOMER, 2, 3)).thenReturn(false);

        assertThatThrownBy(() -> quotas.hold(CAMPAIGN, PRODUCT, CUSTOMER, 2, 3))
                .isInstanceOf(CustomerLimitExceededException.class);
    }

    @Test
    void aQuantityEqualToTheLimitIsHeld() {
        when(repository.tryHold(CAMPAIGN, PRODUCT, CUSTOMER, 3, 3)).thenReturn(true);

        assertThatCode(() -> quotas.hold(CAMPAIGN, PRODUCT, CUSTOMER, 3, 3)).doesNotThrowAnyException();
    }

    /** No limit: the row is still kept (CAM-003 decision), whatever the quantity. */
    @Test
    void withoutALimitTheHoldingIsStillCounted() {
        when(repository.tryHold(CAMPAIGN, PRODUCT, CUSTOMER, 5, null)).thenReturn(true);

        quotas.hold(CAMPAIGN, PRODUCT, CUSTOMER, 5, null);

        verify(repository).tryHold(CAMPAIGN, PRODUCT, CUSTOMER, 5, null);
    }

    @Test
    void aReleaseThatHitsNoRowBreaksRuleThree() {
        when(repository.tryRelease(CAMPAIGN, PRODUCT, CUSTOMER, 2)).thenReturn(false);

        assertThatThrownBy(() -> quotas.release(CAMPAIGN, PRODUCT, CUSTOMER, 2))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(PRODUCT.toString());
    }

    @Test
    void aReleaseThatHitsItsRowSucceeds() {
        when(repository.tryRelease(CAMPAIGN, PRODUCT, CUSTOMER, 2)).thenReturn(true);

        assertThatCode(() -> quotas.release(CAMPAIGN, PRODUCT, CUSTOMER, 2)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void aNonPositiveQuantityIsACallerBug(int quantity) {
        assertThatThrownBy(() -> quotas.hold(CAMPAIGN, PRODUCT, CUSTOMER, quantity, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> quotas.release(CAMPAIGN, PRODUCT, CUSTOMER, quantity))
                .isInstanceOf(IllegalArgumentException.class);
        verify(repository, never()).tryHold(any(), any(), any(), anyInt(), any());
    }
}
