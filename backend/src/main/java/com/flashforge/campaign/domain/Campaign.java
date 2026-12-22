package com.flashforge.campaign.domain;

import java.time.Instant;
import java.util.UUID;

import com.flashforge.shared.error.InvalidRequestException;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A flash-sale campaign ({@code DatabaseDesign.md} §3.2). Allowed transitions: {@code DRAFT → PUBLISHED},
 * {@code PUBLISHED → ENDED} and {@code DRAFT → ENDED}; there is no cancellation. Only a draft can be edited.
 * {@code created_at} and {@code updated_at} are set by the database (ADR-009) and are not mapped.
 */
@Entity
@Table(name = "campaigns")
public class Campaign {

    private static final int NAME_MAX = 200;

    @Id
    private UUID id;

    @Column(nullable = false, length = NAME_MAX)
    private String name;

    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;

    @Column(name = "ends_at", nullable = false)
    private Instant endsAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private CampaignStatus status;

    protected Campaign() {
    }

    private Campaign(UUID id, String name, Instant startsAt, Instant endsAt) {
        this.id = id;
        this.name = name;
        this.startsAt = startsAt;
        this.endsAt = endsAt;
        this.status = CampaignStatus.DRAFT;
    }

    /** A new draft. @throws InvalidRequestException if a value breaks a rule */
    public static Campaign draft(String name, Instant startsAt, Instant endsAt) {
        requireRange(startsAt, endsAt);
        return new Campaign(UUID.randomUUID(), requireName(name), startsAt, endsAt);
    }

    /** Changes the given fields of a draft; {@code null} leaves a field as it is. */
    public void edit(String newName, Instant newStartsAt, Instant newEndsAt) {
        if (status != CampaignStatus.DRAFT) {
            throw new InvalidCampaignTransitionException("Only a DRAFT campaign can be changed.");
        }
        Instant start = newStartsAt != null ? newStartsAt : startsAt;
        Instant end = newEndsAt != null ? newEndsAt : endsAt;
        requireRange(start, end);
        String newValue = newName != null ? requireName(newName) : name;
        name = newValue;
        startsAt = start;
        endsAt = end;
    }

    /** @param hasProducts whether at least one product is in the campaign; publishing needs one */
    public void publish(boolean hasProducts) {
        if (status != CampaignStatus.DRAFT) {
            throw new InvalidCampaignTransitionException("Only a DRAFT campaign can be published.");
        }
        if (!hasProducts) {
            throw new InvalidCampaignTransitionException("A campaign needs at least one product to be published.");
        }
        status = CampaignStatus.PUBLISHED;
    }

    /** Ends a draft or a published campaign early. */
    public void end() {
        if (status == CampaignStatus.ENDED) {
            throw new InvalidCampaignTransitionException("The campaign has already ended.");
        }
        status = CampaignStatus.ENDED;
    }

    /**
     * Products and their prices can be changed until the campaign has ended (stored {@code ENDED} or past
     * {@code ends_at}). @param now the database clock
     */
    public void requireOffersChangeable(Instant now) {
        if (effectiveStatus(now) == EffectiveStatus.ENDED) {
            throw new InvalidCampaignTransitionException("The campaign has ended; its products cannot be changed.");
        }
    }

    /** @param now the database clock */
    public EffectiveStatus effectiveStatus(Instant now) {
        return switch (status) {
            case DRAFT -> EffectiveStatus.DRAFT;
            case ENDED -> EffectiveStatus.ENDED;
            case PUBLISHED -> now.isBefore(startsAt) ? EffectiveStatus.SCHEDULED
                    : now.isBefore(endsAt) ? EffectiveStatus.ACTIVE : EffectiveStatus.ENDED;
        };
    }

    public UUID id() {
        return id;
    }

    public String name() {
        return name;
    }

    public Instant startsAt() {
        return startsAt;
    }

    public Instant endsAt() {
        return endsAt;
    }

    public CampaignStatus status() {
        return status;
    }

    private static String requireName(String value) {
        if (value == null || value.isBlank()) {
            throw new InvalidRequestException("name is required");
        }
        String trimmed = value.strip();
        if (trimmed.length() > NAME_MAX) {
            throw new InvalidRequestException("name must be at most " + NAME_MAX + " characters");
        }
        return trimmed;
    }

    private static void requireRange(Instant startsAt, Instant endsAt) {
        if (startsAt == null || endsAt == null) {
            throw new InvalidRequestException("startsAt and endsAt are required");
        }
        if (!endsAt.isAfter(startsAt)) {
            throw new InvalidRequestException("endsAt must be after startsAt");
        }
    }
}
