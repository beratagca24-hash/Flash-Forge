package com.flashforge.operations.application;

import java.time.Instant;
import java.util.Map;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The response of {@code GET /admin/operations/summary}. Each map has every status of the record as a key, also
 * those without a record (0).
 *
 * @param generatedAt the database clock when the snapshot was read
 * @param overduePayments the {@code UNKNOWN} payments past their deadline; also counted in {@code payments}
 */
public record OperationsSummaryView(Instant generatedAt,
        @Schema(description = "UNKNOWN payments past their reconciliation deadline; also part of payments.UNKNOWN.")
        long overduePayments,
        @Schema(description = "By status: ACTIVE, INACTIVE, ARCHIVED.") Map<String, Long> products,
        @Schema(description = "By effectiveStatus: DRAFT, SCHEDULED, ACTIVE, ENDED.") Map<String, Long> campaigns,
        @Schema(description = "By status: ACTIVE, PAYMENT_PENDING, CONFIRMED, EXPIRED, RELEASED.")
        Map<String, Long> reservations,
        @Schema(description = "By status: PENDING_PAYMENT, CONFIRMED, PAYMENT_FAILED.") Map<String, Long> orders,
        @Schema(description = "By status: PENDING, UNKNOWN, SUCCEEDED, FAILED, VOIDED.") Map<String, Long> payments,
        @Schema(description = "By status: PENDING, PROCESSING, PROCESSED, RETRY_SCHEDULED, DEAD_LETTER.")
        Map<String, Long> events) {
}
