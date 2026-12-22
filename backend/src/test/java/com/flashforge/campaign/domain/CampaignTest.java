package com.flashforge.campaign.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import com.flashforge.shared.error.InvalidRequestException;

class CampaignTest {

    private static final Instant START = Instant.parse("2026-12-24T09:00:00Z");
    private static final Instant END = Instant.parse("2026-12-24T21:00:00Z");

    @Test
    void theEffectiveStatusOfAPublishedCampaignFollowsTheClock() {
        Campaign campaign = Campaign.draft("Sale", START, END);
        assertThat(campaign.effectiveStatus(START)).isEqualTo(EffectiveStatus.DRAFT);

        campaign.publish(true);

        assertThat(campaign.effectiveStatus(START.minusMillis(1))).isEqualTo(EffectiveStatus.SCHEDULED);
        assertThat(campaign.effectiveStatus(START)).isEqualTo(EffectiveStatus.ACTIVE);
        assertThat(campaign.effectiveStatus(END.minusMillis(1))).isEqualTo(EffectiveStatus.ACTIVE);
        assertThat(campaign.effectiveStatus(END)).isEqualTo(EffectiveStatus.ENDED);
    }

    @Test
    void anEndedCampaignIsEndedWhateverTheTime() {
        Campaign campaign = Campaign.draft("Sale", START, END);
        campaign.publish(true);
        campaign.end();

        assertThat(campaign.effectiveStatus(START)).isEqualTo(EffectiveStatus.ENDED);
    }

    @Test
    void onlyTheAllowedTransitionsSucceed() {
        Campaign draft = Campaign.draft("Sale", START, END);
        assertThatThrownBy(() -> draft.publish(false)).isInstanceOf(InvalidCampaignTransitionException.class);
        draft.end();
        assertThatThrownBy(draft::end).isInstanceOf(InvalidCampaignTransitionException.class);
        assertThatThrownBy(() -> draft.publish(true)).isInstanceOf(InvalidCampaignTransitionException.class);

        Campaign published = Campaign.draft("Sale", START, END);
        published.publish(true);
        assertThatThrownBy(() -> published.publish(true)).isInstanceOf(InvalidCampaignTransitionException.class);
        assertThatThrownBy(() -> published.edit("New", null, null))
                .isInstanceOf(InvalidCampaignTransitionException.class);
        published.end();
        assertThat(published.status()).isEqualTo(CampaignStatus.ENDED);
    }

    @Test
    void aRejectedEditChangesNothing() {
        Campaign campaign = Campaign.draft("Sale", START, END);

        assertThatThrownBy(() -> campaign.edit("New", END.plusSeconds(1), null))
                .isInstanceOf(InvalidRequestException.class);

        assertThat(campaign.name()).isEqualTo("Sale");
        assertThat(campaign.startsAt()).isEqualTo(START);
    }

    @Test
    void theRangeMustEndAfterItStarts() {
        assertThatThrownBy(() -> Campaign.draft("Sale", END, START)).isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> Campaign.draft("Sale", START, START)).isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> Campaign.draft("Sale", null, END)).isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> Campaign.draft(" ", START, END)).isInstanceOf(InvalidRequestException.class);
    }
}
