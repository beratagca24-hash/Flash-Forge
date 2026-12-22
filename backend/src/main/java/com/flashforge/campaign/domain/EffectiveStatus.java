package com.flashforge.campaign.domain;

/** The status shown by the API, derived from the stored status and the time range (Architecture.md §6.11). */
public enum EffectiveStatus {
    DRAFT, SCHEDULED, ACTIVE, ENDED
}
