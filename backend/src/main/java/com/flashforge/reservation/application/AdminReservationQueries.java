package com.flashforge.reservation.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.flashforge.operations.application.StatusCounts;
import com.flashforge.reservation.domain.ReservationStatus;
import com.flashforge.reservation.infrastructure.ReservationListRepository;
import com.flashforge.reservation.infrastructure.ReservationListRepository.Filter;
import com.flashforge.reservation.infrastructure.ReservationListRepository.ListedReservation;
import com.flashforge.shared.query.ListDefinition;
import com.flashforge.shared.query.ListParameters;
import com.flashforge.shared.query.ListParameters.TimeRange;
import com.flashforge.shared.query.PageView;
import com.flashforge.shared.query.SortOrder;

/** The Admin reservation list ({@code GET /admin/reservations}, OPS-001). No lock is taken. */
@Service
public class AdminReservationQueries implements StatusCounts {

    static final String STATUS = "status";
    static final String CUSTOMER_ID = "customerId";
    static final String CAMPAIGN_ID = "campaignId";
    static final String PRODUCT_ID = "productId";
    static final String CREATED_FROM = "createdFrom";
    static final String CREATED_TO = "createdTo";

    /** Filters, sort fields and default order of {@code GET /admin/reservations}. */
    static final ListDefinition LIST = new ListDefinition(
            Set.of(STATUS, CUSTOMER_ID, CAMPAIGN_ID, PRODUCT_ID, CREATED_FROM, CREATED_TO),
            ReservationListRepository.SORT_COLUMNS.keySet(), SortOrder.descending("createdAt"));

    private final ReservationListRepository reservations;

    public AdminReservationQueries(ReservationListRepository reservations) {
        this.reservations = reservations;
    }

    /**
     * One page of reservations of every customer. The page and the total are two reads; a read-only REPEATABLE READ
     * transaction makes them see one snapshot (ADR-011, 22.12.2026 addendum).
     *
     * @param query the request's query parameters
     * @throws com.flashforge.shared.error.InvalidRequestException if a parameter breaks a rule
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<AdminReservationView> list(Map<String, List<String>> query) {
        ListParameters parameters = ListParameters.parse(query, LIST);
        TimeRange created = parameters.timeRange(CREATED_FROM, CREATED_TO);
        Filter filter = new Filter(parameters.enumValue(STATUS, ReservationStatus.class).orElse(null),
                parameters.uuid(CUSTOMER_ID).orElse(null), parameters.uuid(CAMPAIGN_ID).orElse(null),
                parameters.uuid(PRODUCT_ID).orElse(null), created.from(), created.to());
        List<AdminReservationView> items = reservations
                .findPage(filter, parameters.sort(), parameters.size(), parameters.offset()).stream()
                .map(AdminReservationQueries::view)
                .toList();
        return PageView.of(items, parameters, reservations.count(filter));
    }

    @Override
    public Subject subject() {
        return Subject.RESERVATIONS;
    }

    @Override
    public Map<ReservationStatus, Long> countByStatus(Instant now) {
        return reservations.countByStatus();
    }

    private static AdminReservationView view(ListedReservation row) {
        return new AdminReservationView(row.id(), row.customerId(), row.campaignId(), row.status(), row.expiresAt(),
                row.productId(), row.quantity(), row.unitPrice(), row.currency(), row.createdAt(), row.updatedAt());
    }
}
