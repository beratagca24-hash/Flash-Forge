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
import com.flashforge.shared.idempotency.IdempotencyKey;
import com.flashforge.shared.idempotency.IdempotentResult;
import com.flashforge.shared.transaction.TransientDbRetryExecutor;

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
    ReservationView get(@PathVariable UUID reservationId) {
        return queries.find(reservationId);
    }

    /** There is no {@code customerId}: the customer is the logged-in user; such a field is ignored. */
    record CreateReservationRequest(UUID campaignId, List<ItemRequest> items) {
    }

    record ItemRequest(UUID productId, Integer quantity) {
    }
}
