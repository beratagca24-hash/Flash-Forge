package com.flashforge.reservation.application;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code flashforge.reservation.*} ({@code Architecture.md} §6.11). Checked when the properties are bound, so
 * the application does not start with a value out of range (fail-fast, C-06).
 *
 * @param ttl how long an {@code ACTIVE} reservation holds its stock; 1 to 30 minutes, default 10
 * @param maxQuantity the largest quantity of one reservation; at least 1, default 5. Independent of the
 *     per-customer campaign limit (CAM-003)
 */
@ConfigurationProperties("flashforge.reservation")
public record ReservationProperties(@DefaultValue("10m") Duration ttl, @DefaultValue("5") int maxQuantity) {

    static final Duration MIN_TTL = Duration.ofMinutes(1);
    static final Duration MAX_TTL = Duration.ofMinutes(30);

    public ReservationProperties {
        if (ttl == null || ttl.compareTo(MIN_TTL) < 0 || ttl.compareTo(MAX_TTL) > 0) {
            throw new IllegalArgumentException(
                    "flashforge.reservation.ttl must be between 1 and 30 minutes, was " + ttl);
        }
        if (maxQuantity < 1) {
            throw new IllegalArgumentException(
                    "flashforge.reservation.max-quantity must be at least 1, was " + maxQuantity);
        }
    }
}
