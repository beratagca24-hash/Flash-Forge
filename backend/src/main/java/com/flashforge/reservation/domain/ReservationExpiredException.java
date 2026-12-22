package com.flashforge.reservation.domain;

import java.util.UUID;

import com.flashforge.shared.error.BusinessException;
import com.flashforge.shared.error.ErrorCode;

/**
 * The reservation is still {@code ACTIVE}, but its time ran out on the database clock before the order could be
 * made (T2 guard, {@code ApiSpecification.md} §4.7); the expiry worker has not released it yet.
 */
public final class ReservationExpiredException extends BusinessException {

    public ReservationExpiredException(UUID reservationId) {
        super(ErrorCode.RESERVATION_EXPIRED, "Reservation " + reservationId + " has expired.");
    }
}
