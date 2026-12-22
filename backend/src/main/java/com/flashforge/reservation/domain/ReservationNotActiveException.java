package com.flashforge.reservation.domain;

import java.util.UUID;

import com.flashforge.shared.error.BusinessException;
import com.flashforge.shared.error.ErrorCode;

/**
 * The reservation is no longer {@code ACTIVE}: an order was already made from it, or it expired or was released
 * (T2 guard, {@code ApiSpecification.md} §4.7). Checked before the expiry.
 */
public final class ReservationNotActiveException extends BusinessException {

    public ReservationNotActiveException(UUID reservationId) {
        super(ErrorCode.RESERVATION_NOT_ACTIVE, "Reservation " + reservationId + " is not active.");
    }
}
