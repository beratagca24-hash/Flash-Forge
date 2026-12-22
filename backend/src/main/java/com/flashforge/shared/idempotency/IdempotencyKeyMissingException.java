package com.flashforge.shared.idempotency;

import com.flashforge.shared.error.BusinessException;
import com.flashforge.shared.error.ErrorCode;

/** The command needs an {@code Idempotency-Key} header and the request has none. */
public final class IdempotencyKeyMissingException extends BusinessException {

    public IdempotencyKeyMissingException() {
        super(ErrorCode.IDEMPOTENCY_KEY_MISSING, "The Idempotency-Key header is required.");
    }
}
