package com.flashforge.shared.error;

import java.net.URI;
import java.util.Locale;

/**
 * The API error catalog ({@code ApiSpecification.md} §7), defined only here. The constant name is the
 * {@code code} sent to clients.
 */
public enum ErrorCode {

    VALIDATION_FAILED(400),
    IDEMPOTENCY_KEY_MISSING(400),
    IDEMPOTENCY_KEY_INVALID(400),
    AUTHENTICATION_REQUIRED(401),
    INVALID_CREDENTIALS(401),
    ACCESS_DENIED(403),
    CSRF_TOKEN_INVALID(403),
    RESOURCE_NOT_FOUND(404),
    PRODUCT_NOT_FOUND(404),
    CAMPAIGN_NOT_FOUND(404),
    RESERVATION_NOT_FOUND(404),
    ORDER_NOT_FOUND(404),
    PAYMENT_NOT_FOUND(404),
    EVENT_NOT_FOUND(404),
    METHOD_NOT_ALLOWED(405),
    NOT_ACCEPTABLE(406),
    PRODUCT_SKU_ALREADY_EXISTS(409),
    INSUFFICIENT_STOCK(409),
    CUSTOMER_LIMIT_EXCEEDED(409),
    CAMPAIGN_NOT_ACTIVE(409),
    PRODUCT_NOT_IN_CAMPAIGN(409),
    RESERVATION_EXPIRED(409),
    RESERVATION_NOT_ACTIVE(409),
    IDEMPOTENCY_KEY_REUSED(409),
    INVENTORY_ADJUSTMENT_CONFLICT(409),
    CAMPAIGN_INVALID_TRANSITION(409),
    PAYMENT_NOT_RECONCILABLE(409),
    RECONCILIATION_IN_PROGRESS(409),
    EVENT_NOT_REPLAYABLE(409),
    UNSUPPORTED_MEDIA_TYPE(415),
    SERVICE_BUSY(503),
    INTERNAL_ERROR(500);

    private static final String TYPE_PREFIX = "https://flashforge.local/problems/";

    private final int status;

    ErrorCode(int status) {
        this.status = status;
    }

    public int status() {
        return status;
    }

    URI type() {
        return URI.create(TYPE_PREFIX + name().toLowerCase(Locale.ROOT).replace('_', '-'));
    }

    String title() {
        String words = name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }

    /** The code for an error that only has an HTTP status, such as one raised by the framework. */
    static ErrorCode forStatus(int status) {
        return switch (status) {
            case 401 -> AUTHENTICATION_REQUIRED;
            case 403 -> ACCESS_DENIED;
            case 404 -> RESOURCE_NOT_FOUND;
            case 405 -> METHOD_NOT_ALLOWED;
            case 406 -> NOT_ACCEPTABLE;
            case 415 -> UNSUPPORTED_MEDIA_TYPE;
            default -> status < 500 ? VALIDATION_FAILED : INTERNAL_ERROR;
        };
    }
}
