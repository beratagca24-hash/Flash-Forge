package com.flashforge.outbox.api;

import java.util.UUID;

import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.flashforge.outbox.application.AdminEventQueries;
import com.flashforge.outbox.application.AdminEventView;
import com.flashforge.outbox.application.OutboxReplay;
import com.flashforge.outbox.application.OutboxReplay.ReplayedEvent;
import com.flashforge.outbox.domain.AggregateType;
import com.flashforge.outbox.domain.OutboxEventStatus;
import com.flashforge.shared.error.ErrorCode;
import com.flashforge.shared.openapi.ApiErrors;
import com.flashforge.shared.openapi.ListQuery;
import com.flashforge.shared.query.PageView;
import com.flashforge.shared.transaction.TransientDbRetryExecutor;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Outbox endpoints of the admin API ({@code ApiSpecification.md} §5). {@code /api/v1/admin/**} requires the
 * {@code ADMIN} role and, for a state change, the CSRF token (SEC-002).
 */
@RestController
@RequestMapping("/api/v1/admin/events")
class AdminOutboxEventController {

    private final OutboxReplay replay;
    private final AdminEventQueries queries;
    private final TransientDbRetryExecutor retryExecutor;

    AdminOutboxEventController(OutboxReplay replay, AdminEventQueries queries, TransientDbRetryExecutor retryExecutor) {
        this.replay = replay;
        this.queries = queries;
        this.retryExecutor = retryExecutor;
    }

    /**
     * {@code 200} with one page of the event history (OPS-001, {@code ApiSpecification.md} §5.5); filters
     * {@code status}, {@code eventType}, {@code aggregateType}, {@code aggregateId} and a creation time range.
     */
    @GetMapping
    @ListQuery(definedBy = AdminEventQueries.class)
    @Parameter(name = "status", in = ParameterIn.QUERY, schema = @Schema(implementation = OutboxEventStatus.class))
    @Parameter(name = "eventType", in = ParameterIn.QUERY, description = "The catalog name of the event "
            + "(Architecture.md §6.9), e.g. InventoryAdjusted.", schema = @Schema(type = "string"))
    @Parameter(name = "aggregateType", in = ParameterIn.QUERY, schema = @Schema(implementation = AggregateType.class))
    @Parameter(name = "aggregateId", in = ParameterIn.QUERY, schema = @Schema(type = "string", format = "uuid"))
    @Parameter(name = "createdFrom", in = ParameterIn.QUERY, description = "Inclusive.",
            schema = @Schema(type = "string", format = "date-time"))
    @Parameter(name = "createdTo", in = ParameterIn.QUERY, description = "Exclusive; not before createdFrom.",
            schema = @Schema(type = "string", format = "date-time"))
    PageView<AdminEventView> list(@RequestParam MultiValueMap<String, String> query) {
        return queries.list(query);
    }

    /**
     * Puts a {@code DEAD_LETTER} event back in the queue (OUT-005): {@code 200} with the replayed event;
     * {@code 404 EVENT_NOT_FOUND}, {@code 409 EVENT_NOT_REPLAYABLE} otherwise. No {@code Idempotency-Key}: a second
     * replay is refused, it never runs the event twice.
     */
    @PostMapping("/{eventId}/replay")
    @ApiErrors({ErrorCode.EVENT_NOT_FOUND, ErrorCode.EVENT_NOT_REPLAYABLE})
    ReplayedEvent replay(@PathVariable UUID eventId) {
        return retryExecutor.call(() -> replay.replay(eventId));
    }
}
