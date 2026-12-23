package com.flashforge.payment.application;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.flashforge.payment.domain.PaymentAttemptStatus;
import com.flashforge.payment.infrastructure.PaymentAttemptListRepository;
import com.flashforge.payment.infrastructure.PaymentAttemptListRepository.Filter;
import com.flashforge.payment.infrastructure.PaymentAttemptListRepository.ListedAttempt;
import com.flashforge.shared.query.ListDefinition;
import com.flashforge.shared.query.ListParameters;
import com.flashforge.shared.query.ListParameters.TimeRange;
import com.flashforge.shared.query.PageView;
import com.flashforge.shared.query.SortOrder;

/**
 * The Admin payment attempt list ({@code GET /admin/payments}, OPS-001). No lock is taken.
 *
 * <p>The {@code overdue=true} filter ({@code ApiSpecification.md} §5, {@code Architecture.md} §6.10) is OPS-005: it is
 * not in {@link #LIST} yet, so a request using it gets {@code 400 VALIDATION_FAILED} instead of an unfiltered list.
 */
@Service
public class AdminPaymentQueries {

    static final String STATUS = "status";
    static final String ORDER_ID = "orderId";
    static final String CREATED_FROM = "createdFrom";
    static final String CREATED_TO = "createdTo";

    /** Filters, sort fields and default order of {@code GET /admin/payments}. */
    static final ListDefinition LIST = new ListDefinition(Set.of(STATUS, ORDER_ID, CREATED_FROM, CREATED_TO),
            PaymentAttemptListRepository.SORT_COLUMNS.keySet(), SortOrder.descending("createdAt"));

    private final PaymentAttemptListRepository attempts;

    public AdminPaymentQueries(PaymentAttemptListRepository attempts) {
        this.attempts = attempts;
    }

    /**
     * One page of payment attempts. The page and the total are two reads; a read-only REPEATABLE READ transaction
     * makes them see one snapshot (ADR-011, 22.12.2026 addendum).
     *
     * @param query the request's query parameters
     * @throws com.flashforge.shared.error.InvalidRequestException if a parameter breaks a rule
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<AdminPaymentView> list(Map<String, List<String>> query) {
        ListParameters parameters = ListParameters.parse(query, LIST);
        TimeRange created = parameters.timeRange(CREATED_FROM, CREATED_TO);
        Filter filter = new Filter(parameters.enumValue(STATUS, PaymentAttemptStatus.class).orElse(null),
                parameters.uuid(ORDER_ID).orElse(null), created.from(), created.to());
        List<AdminPaymentView> items = attempts
                .findPage(filter, parameters.sort(), parameters.size(), parameters.offset()).stream()
                .map(AdminPaymentQueries::view)
                .toList();
        return PageView.of(items, parameters, attempts.count(filter));
    }

    private static AdminPaymentView view(ListedAttempt row) {
        return new AdminPaymentView(row.id(), row.orderId(), row.attemptNumber(), row.provider(), row.status(),
                row.amount(), row.currency(), row.failureCode(), row.authorizationStartedAt(),
                row.authorizeRequestCount(), row.reconcileAttempts(), row.nextReconcileAt(), row.reconcileDeadlineAt(),
                row.lastReconcileError(), row.createdAt(), row.updatedAt());
    }
}
