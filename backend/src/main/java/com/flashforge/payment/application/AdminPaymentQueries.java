package com.flashforge.payment.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.flashforge.operations.application.OverduePayments;
import com.flashforge.operations.application.StatusCounts;
import com.flashforge.payment.domain.PaymentAttemptStatus;
import com.flashforge.payment.infrastructure.PaymentAttemptListRepository;
import com.flashforge.payment.infrastructure.PaymentAttemptListRepository.Filter;
import com.flashforge.payment.infrastructure.PaymentAttemptListRepository.ListedAttempt;
import com.flashforge.shared.query.ListDefinition;
import com.flashforge.shared.query.ListParameters;
import com.flashforge.shared.query.ListParameters.TimeRange;
import com.flashforge.shared.query.PageView;
import com.flashforge.shared.query.SortOrder;
import com.flashforge.shared.time.DatabaseClock;

/**
 * The Admin payment attempt list ({@code GET /admin/payments}, OPS-001). No lock is taken.
 *
 * <p>{@code overdue=true} (OPS-005, {@code Architecture.md} §6.10) keeps only {@code UNKNOWN} attempts whose
 * reconciliation deadline is before the database clock, read once at the start of the transaction; it can be
 * combined with every other filter ({@code status=UNKNOWN&overdue=true} is the overdue list of §6.10). The only
 * value is {@code true}: there is no "not overdue" list, so {@code overdue=false} is {@code 400} rather than
 * silently meaning "no filter".
 */
@Service
public class AdminPaymentQueries implements StatusCounts, OverduePayments {

    static final String STATUS = "status";
    static final String ORDER_ID = "orderId";
    static final String CREATED_FROM = "createdFrom";
    static final String CREATED_TO = "createdTo";
    static final String OVERDUE = "overdue";

    /** Filters, sort fields and default order of {@code GET /admin/payments}. */
    static final ListDefinition LIST = new ListDefinition(
            Set.of(STATUS, ORDER_ID, CREATED_FROM, CREATED_TO, OVERDUE),
            PaymentAttemptListRepository.SORT_COLUMNS.keySet(), SortOrder.descending("createdAt"));

    private final PaymentAttemptListRepository attempts;
    private final DatabaseClock databaseClock;

    public AdminPaymentQueries(PaymentAttemptListRepository attempts, DatabaseClock databaseClock) {
        this.attempts = attempts;
        this.databaseClock = databaseClock;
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
        boolean overdue = parameters.oneOf(OVERDUE, Set.of("true")).isPresent();
        Filter filter = new Filter(parameters.enumValue(STATUS, PaymentAttemptStatus.class).orElse(null),
                parameters.uuid(ORDER_ID).orElse(null), created.from(), created.to(),
                overdue ? databaseClock.now() : null);
        List<AdminPaymentView> items = attempts
                .findPage(filter, parameters.sort(), parameters.size(), parameters.offset()).stream()
                .map(AdminPaymentQueries::view)
                .toList();
        return PageView.of(items, parameters, attempts.count(filter));
    }

    @Override
    public Subject subject() {
        return Subject.PAYMENTS;
    }

    @Override
    public Map<PaymentAttemptStatus, Long> countByStatus(Instant now) {
        return attempts.countByStatus();
    }

    @Override
    public long countOverdue(Instant now) {
        return attempts.count(new Filter(null, null, null, null, now));
    }

    private static AdminPaymentView view(ListedAttempt row) {
        return new AdminPaymentView(row.id(), row.orderId(), row.attemptNumber(), row.provider(), row.status(),
                row.amount(), row.currency(), row.failureCode(), row.authorizationStartedAt(),
                row.authorizeRequestCount(), row.reconcileAttempts(), row.nextReconcileAt(), row.reconcileDeadlineAt(),
                row.lastReconcileError(), row.createdAt(), row.updatedAt());
    }
}
