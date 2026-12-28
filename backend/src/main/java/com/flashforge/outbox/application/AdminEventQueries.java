package com.flashforge.outbox.application;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.flashforge.operations.application.StatusCounts;
import com.flashforge.outbox.domain.AggregateType;
import com.flashforge.outbox.domain.OutboxEventStatus;
import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.outbox.infrastructure.OutboxEventListRepository;
import com.flashforge.outbox.infrastructure.OutboxEventListRepository.Filter;
import com.flashforge.outbox.infrastructure.OutboxEventListRepository.ListedEvent;
import com.flashforge.shared.query.ListDefinition;
import com.flashforge.shared.query.ListParameters;
import com.flashforge.shared.query.ListParameters.TimeRange;
import com.flashforge.shared.query.PageView;
import com.flashforge.shared.query.SortOrder;

import tools.jackson.databind.json.JsonMapper;

/** The Admin event history ({@code GET /admin/events}, OPS-001). No lock is taken. */
@Service
public class AdminEventQueries implements StatusCounts {

    static final String STATUS = "status";
    static final String EVENT_TYPE = "eventType";
    static final String AGGREGATE_TYPE = "aggregateType";
    static final String AGGREGATE_ID = "aggregateId";
    static final String CREATED_FROM = "createdFrom";
    static final String CREATED_TO = "createdTo";

    /** Filters, sort fields and default order of {@code GET /admin/events}. */
    static final ListDefinition LIST = new ListDefinition(
            Set.of(STATUS, EVENT_TYPE, AGGREGATE_TYPE, AGGREGATE_ID, CREATED_FROM, CREATED_TO),
            OutboxEventListRepository.SORT_COLUMNS.keySet(), SortOrder.descending("createdAt"));

    /** The catalog's event names ({@code InventoryAdjusted}, ...), the values of the {@code eventType} filter. */
    private static final Set<String> EVENT_NAMES = Arrays.stream(OutboxEventType.values())
            .map(OutboxEventType::eventName)
            .collect(Collectors.toUnmodifiableSet());

    private final OutboxEventListRepository events;
    private final JsonMapper jsonMapper;

    public AdminEventQueries(OutboxEventListRepository events, JsonMapper jsonMapper) {
        this.events = events;
        this.jsonMapper = jsonMapper;
    }

    /**
     * One page of outbox events. The page and the total are two reads; a read-only REPEATABLE READ transaction makes
     * them see one snapshot (ADR-011, 22.12.2026 addendum).
     *
     * @param query the request's query parameters
     * @throws com.flashforge.shared.error.InvalidRequestException if a parameter breaks a rule
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<AdminEventView> list(Map<String, List<String>> query) {
        ListParameters parameters = ListParameters.parse(query, LIST);
        TimeRange created = parameters.timeRange(CREATED_FROM, CREATED_TO);
        Filter filter = new Filter(parameters.enumValue(STATUS, OutboxEventStatus.class).orElse(null),
                parameters.oneOf(EVENT_TYPE, EVENT_NAMES).orElse(null),
                parameters.enumValue(AGGREGATE_TYPE, AggregateType.class).orElse(null),
                parameters.uuid(AGGREGATE_ID).orElse(null), created.from(), created.to());
        List<AdminEventView> items = events.findPage(filter, parameters.sort(), parameters.size(), parameters.offset())
                .stream()
                .map(this::view)
                .toList();
        return PageView.of(items, parameters, events.count(filter));
    }

    @Override
    public Subject subject() {
        return Subject.EVENTS;
    }

    @Override
    public Map<OutboxEventStatus, Long> countByStatus(Instant now) {
        return events.countByStatus();
    }

    private AdminEventView view(ListedEvent row) {
        return new AdminEventView(row.id(), row.aggregateType(), row.aggregateId(), row.eventType(),
                row.schemaVersion(), jsonMapper.readTree(row.payloadJson()), row.status(), row.attemptCount(),
                row.nextAttemptAt(), row.processedAt(), row.lastError(), row.correlationId(), row.createdAt(),
                row.updatedAt());
    }
}
