package com.flashforge.order.api;

import java.net.URI;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.flashforge.order.application.OrderCreation;
import com.flashforge.order.application.OrderDetailsView;
import com.flashforge.order.application.OrderListItemView;
import com.flashforge.order.application.OrderQueries;
import com.flashforge.order.application.OrderView;
import com.flashforge.order.domain.OrderStatus;
import com.flashforge.shared.error.ErrorCode;
import com.flashforge.shared.idempotency.IdempotencyKey;
import com.flashforge.shared.idempotency.IdempotentResult;
import com.flashforge.shared.observability.Observations;
import com.flashforge.shared.openapi.ApiCreated;
import com.flashforge.shared.openapi.ApiErrors;
import com.flashforge.shared.openapi.ListQuery;
import com.flashforge.shared.query.PageView;
import com.flashforge.shared.transaction.TransientDbRetryExecutor;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * {@code POST /orders} ({@code ApiSpecification.md} §4.7): session, CSRF and {@code Idempotency-Key}.
 * {@code GET /orders/{id}} (§4.8) and {@code GET /orders} (§4.9): session; the owner only.
 *
 * <p>No role rule: the reservation must belong to the logged-in user, and only customers can reserve, so any
 * other session gets {@code 404 RESERVATION_NOT_FOUND}.
 *
 * <p>Every creation request, its retries included, is one observation {@value #CREATE_OBSERVATION} (OPS-003,
 * OPS-004): a span and the timer {@code flashforge_order_create_seconds_count{outcome}}, where {@code outcome} is
 * one of {@code created}, {@code replayed}, {@code reservation_expired}, {@code reservation_not_active},
 * {@code refused} (any other business rule), {@code busy} or {@code error}.
 */
@RestController
@RequestMapping("/api/v1/orders")
class OrderController {

    static final String CREATE_OBSERVATION = "flashforge.order.create";

    /** The refusals that get an outcome of their own; every other business rule is {@code refused}. */
    private static final Map<ErrorCode, String> REFUSALS = Map.of(
            ErrorCode.RESERVATION_EXPIRED, "reservation_expired",
            ErrorCode.RESERVATION_NOT_ACTIVE, "reservation_not_active");

    private final OrderCreation creation;
    private final OrderQueries queries;
    private final TransientDbRetryExecutor retryExecutor;
    private final ObservationRegistry observations;

    OrderController(OrderCreation creation, OrderQueries queries, TransientDbRetryExecutor retryExecutor,
            ObservationRegistry observations) {
        this.creation = creation;
        this.queries = queries;
        this.retryExecutor = retryExecutor;
        this.observations = observations;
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
        IdempotentResult<OrderView> result = Observations.observe(
                Observation.createNotStarted(CREATE_OBSERVATION, observations).contextualName("order create"),
                () -> retryExecutor.call(() -> creation.create(key, request.reservationId())),
                created -> created.replayed() ? "replayed" : "created", REFUSALS);
        OrderView order = result.body();
        ResponseEntity.BodyBuilder response = ResponseEntity.status(result.status())
                .location(URI.create("/api/v1/orders/" + order.orderId()));
        if (result.replayed()) {
            response.header(IdempotentResult.REPLAYED_HEADER, "true");
        }
        return response.body(order);
    }

    /** {@code 200} with one page of the logged-in user's own orders; an administrator has none. */
    @GetMapping
    @ListQuery(definedBy = OrderQueries.class)
    @Parameter(name = "status", in = ParameterIn.QUERY, schema = @Schema(implementation = OrderStatus.class))
    PageView<OrderListItemView> list(@RequestParam MultiValueMap<String, String> query) {
        return queries.list(query);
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
