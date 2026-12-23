package com.flashforge.outbox.application;

import org.springframework.stereotype.Component;

import com.flashforge.outbox.infrastructure.OutboxEventRepository;
import com.flashforge.shared.metrics.CachedGauge;
import com.flashforge.shared.metrics.DatabaseGauges;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * {@code flashforge_outbox_oldest_pending_age_seconds} ({@code Architecture.md} §13, OPS-002): how long the event
 * that has been due longest has waited for the dispatcher (a backlog, a stopped dispatcher, or an event type whose
 * handler is not registered). One read of the first entry of {@code ix_outbox_events_due} per refresh, run by the
 * gauge refresh worker on the worker pool; a metrics request only reads the cached value.
 */
@Component
public class OutboxGauges implements DatabaseGauges {

    static final String OLDEST_PENDING_AGE_METRIC = "flashforge.outbox.oldest.pending.age.seconds";

    private final OutboxEventRepository events;
    private final CachedGauge oldestPendingAge;

    public OutboxGauges(OutboxEventRepository events, MeterRegistry meterRegistry) {
        this.events = events;
        this.oldestPendingAge = CachedGauge.register(meterRegistry, OLDEST_PENDING_AGE_METRIC,
                "How long the outbox event that has been due longest has waited for the dispatcher", "seconds");
    }

    @Override
    public void refresh() {
        oldestPendingAge.set(events.oldestDueAgeSeconds());
    }

    /** The value of {@code flashforge_outbox_oldest_pending_age_seconds} after the last refresh. */
    public double oldestPendingAgeSeconds() {
        return oldestPendingAge.value();
    }
}
