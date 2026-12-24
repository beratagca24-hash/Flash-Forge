package com.flashforge.order.api;

import java.net.URI;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.flashforge.order.application.OrderCreation;
import com.flashforge.order.application.OrderDetailsView;
import com.flashforge.order.application.OrderQueries;
import com.flashforge.order.application.OrderView;
import com.flashforge.shared.error.ErrorCode;
import com.flashforge.shared.idempotency.IdempotencyKey;
import com.flashforge.shared.idempotency.IdempotentResult;
import com.flashforge.shared.openapi.ApiCreated;
import com.flashforge.shared.openapi.ApiErrors;
import com.flashforge.shared.transaction.TransientDbRetryExecutor;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * {@code POST /orders} ({@code ApiSpecification.md} §4.7): session, CSRF and {@code Idempotency-Key}.
 * {@code GET /orders/{id}} (§4.8): session; the owner only.
 *
 * <p>No role rule: the reservation must belong to the logged-in user, and only customers can reserve, so any
 * other session gets {@code 404 RESERVATION_NOT_FOUND}.
 */
@RestController
@RequestMapping("/api/v1/orders")
class OrderController {

    private final OrderCreation creation;
    private final OrderQueries queries;
    private final TransientDbRetryExecutor retryExecutor;

    OrderController(OrderCreation creation, OrderQueries queries, TransientDbRetryExecutor retryExecutor) {
        this.creation = creation;
        this.queries = queries;
        this.retryExecutor = retryExecutor;
    }

    /**
     * {@code 201} with {@code Location}, also for a replay. The stored response has no headers; the location is
     * built again from the order ID in the body (ADR-007 §7).
     */
    @PostMapping
    @ApiCreated(location = "/api/v1/orders/{orderId}")
    @ApiErrors({ErrorCode.RESERVATION_NOT_FOUND, ErrorCode.RESERVATION_EXPIRED, ErrorCode.RESERVATION_NOT_ACTIVE})
    ResponseEntity<OrderView> create(
            @RequestHeader(name = IdempotencyKey.HEADER, required = false) String idempotencyKey,
            @RequestBody CreateOrderRequest request) {
        IdempotencyKey key = IdempotencyKey.parse(idempotencyKey);
        IdempotentResult<OrderView> result = retryExecutor.call(() -> creation.create(key, request.reservationId()));
        OrderView order = result.body();
        ResponseEntity.BodyBuilder response = ResponseEntity.status(result.status())
                .location(URI.create("/api/v1/orders/" + order.orderId()));
        if (result.replayed()) {
            response.header(IdempotentResult.REPLAYED_HEADER, "true");
        }
        return response.body(order);
    }

    /**
     * {@code 200} with the order, its items and the current payment status. Another customer's order is
     * {@code 404 ORDER_NOT_FOUND}, exactly like an unknown one.
     */
    @GetMapping("/{orderId}")
    @ApiErrors(ErrorCode.ORDER_NOT_FOUND)
    OrderDetailsView get(@PathVariable UUID orderId) {
        return queries.find(orderId);
    }

    record CreateOrderRequest(@Schema(requiredMode = Schema.RequiredMode.REQUIRED,
            description = "An ACTIVE reservation of the logged-in customer.") UUID reservationId) {
    }
}
