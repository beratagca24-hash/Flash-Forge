package com.flashforge.identity.domain;

import com.flashforge.shared.error.BusinessException;
import com.flashforge.shared.error.ErrorCode;

/** One answer for an unknown email, a wrong password and a disabled account, so accounts cannot be probed. */
public final class InvalidCredentialsException extends BusinessException {

    public InvalidCredentialsException() {
        super(ErrorCode.INVALID_CREDENTIALS, "Email or password is incorrect.");
    }
}
