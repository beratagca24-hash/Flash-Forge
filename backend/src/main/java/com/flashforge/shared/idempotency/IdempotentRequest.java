package com.flashforge.shared.idempotency;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

/**
 * One execution request of an idempotent command.
 *
 * @param principalId the authenticated user; keys of different users never meet (ADR-007 §1)
 * @param canonicalRequest the request content that decides the command's effect, in a fixed form: the
 *     validated body fields and the path parameters, with no whitespace or field-order freedom. Two requests
 *     with the same effect must produce the same string.
 */
public record IdempotentRequest(IdempotencyScope scope, UUID principalId, IdempotencyKey key,
        String canonicalRequest) {

    public IdempotentRequest {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(principalId, "principalId");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(canonicalRequest, "canonicalRequest");
    }

    /** SHA-256 of the canonical request as 64 lowercase hex characters ({@code request_hash}). */
    public String requestHash() {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonicalRequest.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            // Every Java platform must provide SHA-256 (MessageDigest specification).
            throw new IllegalStateException(impossible);
        }
    }
}
