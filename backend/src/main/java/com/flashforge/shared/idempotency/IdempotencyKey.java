package com.flashforge.shared.idempotency;

import java.util.regex.Pattern;

/**
 * The value of the {@code Idempotency-Key} header (ADR-007 §6): 1–255 characters from {@code A-Z},
 * {@code a-z}, {@code 0-9}, {@code _} and {@code -}. A UUID is recommended.
 */
public record IdempotencyKey(String value) {

    public static final String HEADER = "Idempotency-Key";

    /** 255 is the width of {@code idempotency_records.idempotency_key}. */
    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9_-]{1,255}");

    /** @throws IdempotencyKeyInvalidException if the value breaks the format */
    public IdempotencyKey {
        if (value == null || !VALID.matcher(value).matches()) {
            throw new IdempotencyKeyInvalidException();
        }
    }

    /**
     * @param header the header value, {@code null} if the request has none
     * @throws IdempotencyKeyMissingException if there is no header
     * @throws IdempotencyKeyInvalidException if the value breaks the format
     */
    public static IdempotencyKey parse(String header) {
        if (header == null) {
            throw new IdempotencyKeyMissingException();
        }
        return new IdempotencyKey(header);
    }
}
