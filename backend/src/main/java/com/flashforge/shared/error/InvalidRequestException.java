package com.flashforge.shared.error;

/** Input that breaks a rule of the API ({@code 400 VALIDATION_FAILED}). The message names the rule. */
public final class InvalidRequestException extends BusinessException {

    public InvalidRequestException(String message) {
        super(ErrorCode.VALIDATION_FAILED, message);
    }
}
