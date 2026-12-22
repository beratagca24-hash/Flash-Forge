package com.flashforge.shared.idempotency;

import com.flashforge.shared.error.BusinessException;
import com.flashforge.shared.error.ErrorCode;

/** The {@code Idempotency-Key} header breaks the format. The message does not repeat the value. */
public final class IdempotencyKeyInvalidException extends BusinessException {

    public IdempotencyKeyInvalidException() {
        super(ErrorCode.IDEMPOTENCY_KEY_INVALID,
                "The Idempotency-Key header must be 1-255 characters of A-Z, a-z, 0-9, '_' or '-'.");
    }
}
