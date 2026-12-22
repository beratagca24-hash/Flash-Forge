package com.flashforge.order.domain;

import java.util.UUID;

import com.flashforge.shared.error.BusinessException;
import com.flashforge.shared.error.ErrorCode;

/**
 * The order does not exist or belongs to another customer. The two cases are reported the same way, so a customer
 * cannot learn whether someone else's order exists (SEC-003: {@code 404}, never {@code 403}).
 */
public final class OrderNotFoundException extends BusinessException {

    public OrderNotFoundException(UUID orderId) {
        super(ErrorCode.ORDER_NOT_FOUND, "Order " + orderId + " was not found.");
    }
}
