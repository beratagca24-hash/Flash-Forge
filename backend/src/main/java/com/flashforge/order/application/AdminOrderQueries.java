package com.flashforge.order.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.flashforge.operations.application.StatusCounts;
import com.flashforge.order.domain.OrderStatus;
import com.flashforge.order.infrastructure.OrderListRepository;
import com.flashforge.order.infrastructure.OrderListRepository.Filter;
import com.flashforge.order.infrastructure.OrderListRepository.ListedOrder;
import com.flashforge.shared.query.ListDefinition;
import com.flashforge.shared.query.ListParameters;
import com.flashforge.shared.query.ListParameters.TimeRange;
import com.flashforge.shared.query.PageView;
import com.flashforge.shared.query.SortOrder;

/** The Admin order list ({@code GET /admin/orders}, OPS-001). No lock is taken. */
@Service
public class AdminOrderQueries implements StatusCounts {

    static final String STATUS = "status";
    static final String CUSTOMER_ID = "customerId";
    static final String RESERVATION_ID = "reservationId";
    static final String CREATED_FROM = "createdFrom";
    static final String CREATED_TO = "createdTo";

    /** Filters, sort fields and default order of {@code GET /admin/orders}. */
    static final ListDefinition LIST = new ListDefinition(
            Set.of(STATUS, CUSTOMER_ID, RESERVATION_ID, CREATED_FROM, CREATED_TO),
            OrderListRepository.SORT_COLUMNS.keySet(), SortOrder.descending("createdAt"));

    private final OrderListRepository orders;

    public AdminOrderQueries(OrderListRepository orders) {
        this.orders = orders;
    }

    /**
     * One page of orders of every customer. The page and the total are two reads; a read-only REPEATABLE READ
     * transaction makes them see one snapshot (ADR-011, 22.12.2026 addendum).
     *
     * @param query the request's query parameters
     * @throws com.flashforge.shared.error.InvalidRequestException if a parameter breaks a rule
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<AdminOrderView> list(Map<String, List<String>> query) {
        ListParameters parameters = ListParameters.parse(query, LIST);
        TimeRange created = parameters.timeRange(CREATED_FROM, CREATED_TO);
        Filter filter = new Filter(parameters.enumValue(STATUS, OrderStatus.class).orElse(null),
                parameters.uuid(CUSTOMER_ID).orElse(null), parameters.uuid(RESERVATION_ID).orElse(null),
                created.from(), created.to());
        List<AdminOrderView> items = orders.findPage(filter, parameters.sort(), parameters.size(), parameters.offset())
                .stream()
                .map(AdminOrderQueries::view)
                .toList();
        return PageView.of(items, parameters, orders.count(filter));
    }

    @Override
    public Subject subject() {
        return Subject.ORDERS;
    }

    @Override
    public Map<OrderStatus, Long> countByStatus(Instant now) {
        return orders.countByStatus();
    }

    private static AdminOrderView view(ListedOrder row) {
        return new AdminOrderView(row.id(), row.orderNumber(), row.reservationId(), row.customerId(), row.status(),
                row.totalAmount(), row.currency(), row.createdAt(), row.updatedAt());
    }
}
