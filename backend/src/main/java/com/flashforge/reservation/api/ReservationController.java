package com.flashforge.reservation.api;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.flashforge.reservation.application.ReservationCreation;
import com.flashforge.reservation.application.ReservationQueries;
import com.flashforge.reservation.application.ReservationView;
import com.flashforge.reservation.domain.ReservationRequest;
import com.flashforge.shared.error.ErrorCode;
import com.flashforge.shared.idempotency.IdempotencyKey;
import com.flashforge.shared.idempotency.IdempotentResult;
import com.flashforge.shared.openapi.ApiCreated;
import com.flashforge.shared.openapi.ApiErrors;
import com.flashforge.shared.transaction.TransientDbRetryExecutor;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * {@code POST /reservations} ({@code ApiSpecification.md} §4.5): session, CSRF and {@code Idempotency-Key}.
 * {@code GET /reservations/{id}} (§4.6): session; the owner only.
 */
@RestController
@RequestMapping("/api/v1/reservations")
class ReservationController {

    private final ReservationCreation creation;
    private final ReservationQueries queries;
    private final TransientDbRetryExecutor retryExecutor;

    ReservationController(ReservationCreation creation, ReservationQueries queries,
            TransientDbRetryExecutor retryExecutor) {
        this.creation = creation;
        this.queries = queries;
        this.retryExecutor = retryExecutor;
    }

    /**
     * {@code 201} with {@code Location}, also for a replay. The stored response has no headers; the location is
     * built again from the reservation ID in the body (ADR-007 §7).
     */
    @PostMapping
    @ApiCreated(location = "/api/v1/reservations/{reservationId}")
    @ApiErrors({ErrorCode.CAMPAIGN_NOT_FOUND, ErrorCode.PRODUCT_NOT_FOUND, ErrorCode.CAMPAIGN_NOT_ACTIVE,
            ErrorCode.PRODUCT_NOT_IN_CAMPAIGN, ErrorCode.CUSTOMER_LIMIT_EXCEEDED, ErrorCode.INSUFFICIENT_STOCK})
    ResponseEntity<ReservationView> create(
            @RequestHeader(name = IdempotencyKey.HEADER, required = false) String idempotencyKey,
            @RequestBody CreateReservationRequest request) {
        IdempotencyKey key = IdempotencyKey.parse(idempotencyKey);
        List<ReservationRequest.Line> items = request.items() == null ? null
                : request.items().stream()
                        .map(item -> item == null ? null : new ReservationRequest.Line(item.productId(), item.quantity()))
                        .toList();
        IdempotentResult<ReservationView> result =
                retryExecutor.call(() -> creation.create(key, request.campaignId(), items));
        ReservationView reservation = result.body();
        ResponseEntity.BodyBuilder response = ResponseEntity.status(result.status())
                .location(URI.create("/api/v1/reservations/" + reservation.reservationId()));
        if (result.replayed()) {
            response.header(IdempotentResult.REPLAYED_HEADER, "true");
        }
        return response.body(reservation);
    }

    /**
     * {@code 200} with the same body as the creation response. Another customer's reservation is
     * {@code 404 RESERVATION_NOT_FOUND}, exactly like an unknown one.
     */
    @GetMapping("/{reservationId}")
    @ApiErrors(ErrorCode.RESERVATION_NOT_FOUND)
    ReservationView get(@PathVariable UUID reservationId) {
        return queries.find(reservationId);
    }

    /** There is no {@code customerId}: the customer is the logged-in user; such a field is ignored. */
    record CreateReservationRequest(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "No sale without a campaign.")
            UUID campaignId,
            @ArraySchema(minItems = 1, maxItems = 1, arraySchema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "Exactly one product per reservation (MVP).")) List<ItemRequest> items) {
    }

    record ItemRequest(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID productId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1", description = "A JSON integer from 1 "
                    + "to flashforge.reservation.max-quantity (5 by default).") Integer quantity) {
    }
}
