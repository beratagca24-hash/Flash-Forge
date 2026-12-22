package com.flashforge.reservation.domain;

import java.util.UUID;

import com.flashforge.shared.error.BusinessException;
import com.flashforge.shared.error.ErrorCode;

/**
 * The reservation does not exist or belongs to another customer. The two cases are reported the same way, so
 * a customer cannot learn whether someone else's reservation exists (SEC-003: {@code 404}, never {@code 403}).
 */
public final class ReservationNotFoundException extends BusinessException {

    public ReservationNotFoundException(UUID reservationId) {
        super(ErrorCode.RESERVATION_NOT_FOUND, "Reservation " + reservationId + " was not found.");
    }
}
