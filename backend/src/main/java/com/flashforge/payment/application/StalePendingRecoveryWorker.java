package com.flashforge.payment.application;

import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.flashforge.payment.application.PaymentAttemptTransitions.StaleRecoveryOutcome;
import com.flashforge.payment.infrastructure.PaymentAttemptRepository;
import com.flashforge.shared.correlation.CorrelationId;
import com.flashforge.shared.transaction.TransientDbRetryExecutor;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * The stale {@code PENDING} recovery worker (PAY-004, {@code Architecture.md} §6.5, ADR-006 §6, ADR-010 §1): applies
 * T6' to dispatched attempts that stayed {@code PENDING} for {@code flashforge.payment.stale-pending-threshold}
 * (5 min) since {@code authorization_started_at} — the dispatch began, but no outcome was recorded (the handler
 * crashed after its call, or the {@code OrderCreated} event was dead-lettered after D0). The attempt becomes
 * {@code UNKNOWN} with {@code next_reconcile_at = clock}, so reconciliation (PAY-003) asks the provider at once.
 * Attempts that were never dispatched ({@code authorization_started_at IS NULL}, A0) are never touched, however old:
 * an outbox backlog must not turn into voided payments (§6.5.3).
 *
 * <p>A round ({@link #runOnce()}) processes stale attempts one by one, each in its own transaction
 * ({@link PaymentAttemptTransitions#recoverNextStalePending}: {@code FOR UPDATE SKIP LOCKED}, T6', commit), until
 * none is left or {@code batch-size} attempts were locked. An attempt whose transaction still fails after the
 * retries of {@link TransientDbRetryExecutor} is logged and passed over for the rest of the round; the next round
 * tries it again.
 *
 * <p>Each attempt is its own unit of work: its stored correlation ID, or a new one if it has none, is in the MDC
 * while it is recovered (ADR-010 §5); the {@code PaymentOutcomeUnknown} event carries it. Metrics (§13; read
 * through {@code /actuator/metrics}, OPS-002): the counter {@code flashforge_payment_stale_pending_recovered_total},
 * and the gauge {@code flashforge_payment_not_dispatched_oldest_age_seconds} (the age of the oldest A0 attempt on
 * the database clock), refreshed at the end of every round.
 *
 * <p>Call {@link #runOnce()} outside a transaction on a worker scheduler thread, so that it uses the worker
 * connection pool; the schedule is set up in {@code PaymentWorkersConfiguration}.
 */
public class StalePendingRecoveryWorker {

    /** {@code flashforge_payment_stale_pending_recovered_total} (Architecture.md §13). */
    static final String RECOVERED_METRIC = "flashforge.payment.stale.pending.recovered";

    /** {@code flashforge_payment_not_dispatched_oldest_age_seconds} (Architecture.md §13). */
    static final String NOT_DISPATCHED_AGE_METRIC = "flashforge.payment.not.dispatched.oldest.age.seconds";

    private static final Logger log = LoggerFactory.getLogger(StalePendingRecoveryWorker.class);

    private final PaymentAttemptTransitions transitions;
    private final PaymentAttemptRepository attempts;
    private final TransientDbRetryExecutor retryExecutor;
    private final Duration threshold;
    private final int batchSize;
    private final MeterRegistry meterRegistry;
    private final AtomicReference<Double> oldestNotDispatchedAgeSeconds = new AtomicReference<>(0.0);

    public StalePendingRecoveryWorker(PaymentAttemptTransitions transitions, PaymentAttemptRepository attempts,
            TransientDbRetryExecutor retryExecutor, PaymentProperties properties, MeterRegistry meterRegistry) {
        this.transitions = Objects.requireNonNull(transitions, "transitions");
        this.attempts = Objects.requireNonNull(attempts, "attempts");
        this.retryExecutor = Objects.requireNonNull(retryExecutor, "retryExecutor");
        this.threshold = properties.stalePendingThreshold();
        this.batchSize = properties.stalePendingRecovery().batchSize();
        this.meterRegistry = Objects.requireNonNull(meterRegistry, "meterRegistry");
        // Registered at 0, so the counter is visible before the first recovery (OPS-002).
        meterRegistry.counter(RECOVERED_METRIC);
        Gauge.builder(NOT_DISPATCHED_AGE_METRIC, oldestNotDispatchedAgeSeconds, AtomicReference::get)
                .description("Age of the oldest payment attempt that was never sent to the provider (A0)")
                .baseUnit("seconds")
                .strongReference(true)
                .register(meterRegistry);
    }

    /**
     * One round. Must be called outside a transaction.
     *
     * @return how many attempts T6' made {@code UNKNOWN}
     */
    public int runOnce() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("The stale PENDING recovery must run outside a transaction");
        }
        Set<UUID> failed = new HashSet<>();
        int recovered = 0;
        for (int claims = 0; claims < batchSize; claims++) {
            AtomicReference<UUID> locked = new AtomicReference<>();
            try {
                List<UUID> excluded = List.copyOf(failed);
                StaleRecoveryOutcome outcome = retryExecutor.call(() -> {
                    locked.set(null);
                    return transitions.recoverNextStalePending(threshold, excluded, (attemptId, correlationId) -> {
                        locked.set(attemptId);
                        MDC.put(CorrelationId.MDC_KEY, CorrelationId.resolve(correlationId));
                    });
                });
                if (outcome == StaleRecoveryOutcome.NONE_DUE) {
                    break;
                }
                if (outcome == StaleRecoveryOutcome.RECOVERED) {
                    recovered++;
                    meterRegistry.counter(RECOVERED_METRIC).increment();
                    // Normally zero: each recovery means an outbox or handler problem (§13 alarm).
                    log.warn("Payment attempt {} stayed PENDING for {} after its dispatch started; T6' made it UNKNOWN"
                            + " for reconciliation", locked.get(), threshold);
                }
            } catch (RuntimeException failure) {
                UUID attemptId = locked.get();
                if (attemptId == null) {
                    // Not tied to an attempt (e.g. no connection): the rest of the round would fail the same way.
                    log.warn("Stale PENDING round stopped: no payment attempt could be locked", failure);
                    break;
                }
                failed.add(attemptId);
                log.error("Payment attempt {} could not be recovered; skipped for the rest of this round", attemptId,
                        failure);
            } finally {
                MDC.remove(CorrelationId.MDC_KEY);
            }
        }
        refreshNotDispatchedAge();
        return recovered;
    }

    /** The value of {@code flashforge_payment_not_dispatched_oldest_age_seconds} after the last round. */
    public double oldestNotDispatchedAgeSeconds() {
        return oldestNotDispatchedAgeSeconds.get();
    }

    private void refreshNotDispatchedAge() {
        try {
            oldestNotDispatchedAgeSeconds.set(retryExecutor.call(attempts::oldestNotDispatchedAgeSeconds));
        } catch (RuntimeException failure) {
            log.warn("The age of the oldest undispatched payment attempt could not be read; the gauge keeps {}",
                    oldestNotDispatchedAgeSeconds.get(), failure);
        }
    }
}
