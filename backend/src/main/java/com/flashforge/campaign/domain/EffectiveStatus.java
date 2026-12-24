package com.flashforge.campaign.domain;

import java.time.Instant;

/** The status shown by the API, derived from the stored status and the time range (Architecture.md §6.11). */
public enum EffectiveStatus {
    DRAFT, SCHEDULED, ACTIVE, ENDED;

    /**
     * {@code SCHEDULED} before {@code startsAt}, {@code ACTIVE} in {@code [startsAt, endsAt)}, {@code ENDED} from
     * {@code endsAt} on; a draft and a stored {@code ENDED} keep their status whatever the time.
     *
     * @param now the database clock (ADR-009)
     */
    public static EffectiveStatus of(CampaignStatus status, Instant startsAt, Instant endsAt, Instant now) {
        return switch (status) {
            case DRAFT -> DRAFT;
            case ENDED -> ENDED;
            case PUBLISHED -> now.isBefore(startsAt) ? SCHEDULED : now.isBefore(endsAt) ? ACTIVE : ENDED;
        };
    }
}
