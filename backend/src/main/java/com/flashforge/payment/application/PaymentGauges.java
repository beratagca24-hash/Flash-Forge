package com.flashforge.payment.application;

import org.springframework.stereotype.Component;

import com.flashforge.payment.infrastructure.PaymentAttemptRepository;
import com.flashforge.payment.infrastructure.PaymentAttemptRepository.OverdueSummary;
import com.flashforge.shared.metrics.CachedGauge;
import com.flashforge.shared.metrics.DatabaseGauges;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * The overdue gauges of {@code Architecture.md} §6.10 and §13 (OPS-005): {@code
 * flashforge_payment_reconciliation_overdue} (the number of {@code UNKNOWN} attempts past their deadline) and
 * {@code flashforge_payment_reconciliation_overdue_oldest_age_seconds} (how long ago the oldest of those deadlines
 * passed). One indexed aggregate per refresh, run by the gauge refresh worker on the worker pool; a metrics request
 * only reads the cached values.
 *
 * <p>{@code flashforge_payment_not_dispatched_oldest_age_seconds} is refreshed by {@link StalePendingRecoveryWorker}
 * at the end of each of its rounds (PAY-004).
 */
@Component
public class PaymentGauges implements DatabaseGauges {

    static final String OVERDUE_METRIC = "flashforge.payment.reconciliation.overdue";
    static final String OVERDUE_AGE_METRIC = "flashforge.payment.reconciliation.overdue.oldest.age.seconds";

    private final PaymentAttemptRepository attempts;
    private final CachedGauge overdue;
    private final CachedGauge oldestOverdueAge;

    public PaymentGauges(PaymentAttemptRepository attempts, MeterRegistry meterRegistry) {
        this.attempts = attempts;
        this.overdue = CachedGauge.register(meterRegistry, OVERDUE_METRIC,
                "UNKNOWN payment attempts whose reconciliation deadline has passed", null);
        this.oldestOverdueAge = CachedGauge.register(meterRegistry, OVERDUE_AGE_METRIC,
                "Time since the reconciliation deadline of the oldest overdue payment attempt passed", "seconds");
    }

    @Override
    public void refresh() {
        OverdueSummary summary = attempts.overdueSummary();
        overdue.set(summary.count());
        oldestOverdueAge.set(summary.oldestAgeSeconds());
    }

    /** The value of {@code flashforge_payment_reconciliation_overdue} after the last refresh. */
    public double overdueCount() {
        return overdue.value();
    }

    /** The value of {@code flashforge_payment_reconciliation_overdue_oldest_age_seconds} after the last refresh. */
    public double oldestOverdueAgeSeconds() {
        return oldestOverdueAge.value();
    }
}
