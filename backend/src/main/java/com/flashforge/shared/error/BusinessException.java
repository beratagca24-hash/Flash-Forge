package com.flashforge.shared.error;

import java.util.Objects;

/**
 * Base type for expected business rule violations (ProjectRules §3).
 *
 * <p>It is unchecked so that it always rolls back the surrounding transaction and is never swallowed
 * inside one. {@link #errorCode()} is its entry in the API error catalog, which also
 * gives the HTTP status. The message is sent to the client, so it must not contain internal or sensitive data.
 */
public abstract class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;

    protected BusinessException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode");
    }

    public ErrorCode errorCode() {
        return errorCode;
    }

    public String code() {
        return errorCode.name();
    }
}
