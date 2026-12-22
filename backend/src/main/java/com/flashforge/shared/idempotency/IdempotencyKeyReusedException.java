package com.flashforge.shared.idempotency;

import com.flashforge.shared.error.BusinessException;
import com.flashforge.shared.error.ErrorCode;

/** The key was already used, by the same principal and command, for a request with different content. */
public final class IdempotencyKeyReusedException extends BusinessException {

    public IdempotencyKeyReusedException() {
        super(ErrorCode.IDEMPOTENCY_KEY_REUSED,
                "The Idempotency-Key was already used for a request with different content.");
    }
}
