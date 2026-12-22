package com.flashforge.shared.idempotency;

import org.springframework.http.HttpStatus;

/**
 * The response of an idempotent command: produced now, or replayed from the stored record.
 *
 * @param replayed {@code true} if the response was stored by an earlier request with the same key; the API
 *     then adds {@value #REPLAYED_HEADER}{@code : true}
 */
public record IdempotentResult<R>(HttpStatus status, R body, boolean replayed) {

    public static final String REPLAYED_HEADER = "Idempotent-Replayed";
}
