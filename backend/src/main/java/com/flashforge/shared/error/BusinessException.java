package com.flashforge.shared.error;

import java.util.Objects;

/**
 * Base type for expected business rule violations (ProjectRules §3).
 *
 * <p>It is unchecked so that it always rolls back the surrounding transaction and is never swallowed
 * inside one. {@link #code()} is the stable machine-readable error code from the API error catalog
 * ({@code ApiSpecification.md} §7); the API layer maps it to an HTTP status.
 */
public abstract class BusinessException extends RuntimeException {

    private final String code;

    protected BusinessException(String code, String message) {
        super(message);
        this.code = Objects.requireNonNull(code, "code");
    }

    public String code() {
        return code;
    }
}
