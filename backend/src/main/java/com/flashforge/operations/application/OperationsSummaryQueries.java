package com.flashforge.operations.application;

import java.time.Instant;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.flashforge.operations.application.StatusCounts.Subject;
import com.flashforge.shared.time.DatabaseClock;

/** The numbers of the Admin overview ({@code GET /admin/operations/summary}). No lock is taken. */
@Service
public class OperationsSummaryQueries {

    private final Map<Subject, StatusCounts> counts = new EnumMap<>(Subject.class);
    private final OverduePayments overduePayments;
    private final DatabaseClock clock;

    /** @throws IllegalStateException if a subject has no implementation or more than one */
    public OperationsSummaryQueries(List<StatusCounts> counts, OverduePayments overduePayments, DatabaseClock clock) {
        for (StatusCounts count : counts) {
            if (this.counts.put(count.subject(), count) != null) {
                throw new IllegalStateException("More than one StatusCounts for " + count.subject());
            }
        }
        for (Subject subject : Subject.values()) {
            if (!this.counts.containsKey(subject)) {
                throw new IllegalStateException("No StatusCounts for " + subject);
            }
        }
        this.overduePayments = overduePayments;
        this.clock = clock;
    }

    /**
     * Every module counts its own table. A read-only REPEATABLE READ transaction makes the reads see one snapshot
     * (ADR-011, 22.12.2026 addendum), and the clock is read once: the numbers fit together.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OperationsSummaryView summary() {
        Instant now = clock.now();
        return new OperationsSummaryView(now, overduePayments.countOverdue(now), count(Subject.PRODUCTS, now),
                count(Subject.CAMPAIGNS, now), count(Subject.RESERVATIONS, now), count(Subject.ORDERS, now),
                count(Subject.PAYMENTS, now), count(Subject.EVENTS, now));
    }

    private Map<String, Long> count(Subject subject, Instant now) {
        Map<String, Long> byName = new LinkedHashMap<>();
        counts.get(subject).countByStatus(now).forEach((status, count) -> byName.put(status.name(), count));
        return byName;
    }
}
