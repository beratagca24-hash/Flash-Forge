package com.flashforge.reservation.application;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code flashforge.reservation.expiry.*}: the expiry worker ({@code Architecture.md} §6.4, §9.5). Checked when
 * the properties are bound, so the application does not start with an unusable value.
 *
 * @param enabled whether the worker runs on its schedule; the test profile turns it off and tests run rounds
 *     themselves
 * @param interval the pause between two polls; positive, default 1 second
 * @param batchSize the most reservations one poll claims, each in its own transaction; at least 1, default 100
 */
@ConfigurationProperties("flashforge.reservation.expiry")
public record ReservationExpiryProperties(@DefaultValue("true") boolean enabled,
        @DefaultValue("1s") Duration interval, @DefaultValue("100") int batchSize) {

    public ReservationExpiryProperties {
        if (interval == null || interval.isNegative() || interval.isZero()) {
            throw new IllegalArgumentException(
                    "flashforge.reservation.expiry.interval must be positive, was " + interval);
        }
        if (batchSize < 1) {
            throw new IllegalArgumentException(
                    "flashforge.reservation.expiry.batch-size must be at least 1, was " + batchSize);
        }
    }
}
