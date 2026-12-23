package com.flashforge.outbox.application;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.outbox.infrastructure.OutboxEventRepository;
import com.flashforge.outbox.infrastructure.OutboxEventRepository.ClaimedRow;
import com.flashforge.shared.correlation.CorrelationId;
import com.flashforge.shared.transaction.TransientDbRetryExecutor;
import com.flashforge.shared.worker.LeaseTokens;
import com.flashforge.shared.worker.WorkerLeaseProperties;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * The outbox worker (OUT-002 – OUT-004, {@code Architecture.md} §6.8, ADR-005, ADR-010): claims events one at a
 * time under a lease and hands each to its handler, or marks it {@code PROCESSED} when the catalog names no
 * handler for its type.
 *
 * <p>A round ({@link #runOnce()}) repeats claim → handle → record until no event is due or {@code max-per-poll}
 * events were claimed. Every claim is one statement that leases exactly one event with a new token
 * ({@link OutboxEventRepository#claimNext}); there is no batch claim. Several rounds, also on other instances, can
 * run at once: {@code SKIP LOCKED} and the token keep them from handling the same event concurrently, and an
 * event whose owner crashed is claimed again once its lease has expired (attempt counted again).
 *
 * <p>Per event:
 * <ol>
 *   <li>If the claim exceeded the attempt limit, the event is dead-lettered without running its handler.</li>
 *   <li>Without a handler (catalog: none) it is marked {@code PROCESSED} (O-09). With one, the handler runs and
 *       completes the event in its own business transaction ({@link OutboxEventHandler}).</li>
 *   <li>On failure: {@link NonRetryableOutboxEventException} → {@code DEAD_LETTER}; any other exception →
 *       {@code RETRY_SCHEDULED} with backoff ({@link OutboxRetryPolicy}), or {@code DEAD_LETTER} if it was the last
 *       attempt. These writes are separate single statements guarded by the token.</li>
 *   <li>Lease lost (a guarded write changed no row): nothing is written; the new owner handles the event.</li>
 * </ol>
 * A failure of one event never stops the round. A failure to record a failure leaves the event leased; it is
 * claimed again when its lease expires.
 *
 * <p>Each event is its own unit of work: its stored correlation ID, or a new one if it has none, is in the MDC
 * while it is handled (ADR-010 §5) and removed afterwards.
 *
 * <p>Call {@link #runOnce()} outside a transaction on a worker scheduler thread, so that it uses the worker
 * connection pool; the schedule is set up in {@link OutboxDispatcherConfiguration}.
 */
public class OutboxDispatcher {

    /** {@code flashforge_worker_lease_lost_total} (Architecture.md §13). */
    static final String LEASE_LOST_METRIC = "flashforge.worker.lease.lost";

    /** {@code flashforge_outbox_dead_letter_total} (Architecture.md §13). */
    static final String DEAD_LETTER_METRIC = "flashforge.outbox.dead.letter";

    private static final Logger log = LoggerFactory.getLogger(OutboxDispatcher.class);

    private final OutboxEventRepository events;
    private final OutboxEventHandlerRegistry handlers;
    private final OutboxRetryPolicy retryPolicy;
    private final TransientDbRetryExecutor retryExecutor;
    private final WorkerLeaseProperties leaseProperties;
    private final int maxPerPoll;
    private final MeterRegistry meterRegistry;
    private final List<String> dispatchableTypes;

    public OutboxDispatcher(OutboxEventRepository events, OutboxEventHandlerRegistry handlers,
            OutboxRetryPolicy retryPolicy, TransientDbRetryExecutor retryExecutor,
            WorkerLeaseProperties leaseProperties, int maxPerPoll, MeterRegistry meterRegistry) {
        this.events = Objects.requireNonNull(events, "events");
        this.handlers = Objects.requireNonNull(handlers, "handlers");
        this.retryPolicy = Objects.requireNonNull(retryPolicy, "retryPolicy");
        this.retryExecutor = Objects.requireNonNull(retryExecutor, "retryExecutor");
        this.leaseProperties = Objects.requireNonNull(leaseProperties, "leaseProperties");
        if (maxPerPoll < 1) {
            throw new IllegalArgumentException("maxPerPoll must be at least 1, was " + maxPerPoll);
        }
        this.maxPerPoll = maxPerPoll;
        this.meterRegistry = Objects.requireNonNull(meterRegistry, "meterRegistry");
        // Registered at 0, so both counters are visible before their first event (OPS-002).
        meterRegistry.counter(LEASE_LOST_METRIC, "worker", "outbox");
        meterRegistry.counter(DEAD_LETTER_METRIC);
        this.dispatchableTypes = handlers.dispatchableTypes().stream().map(OutboxEventType::eventName).toList();
    }

    /**
     * One round. Must be called outside a transaction.
     *
     * @return how many events were claimed
     */
    public int runOnce() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("The outbox dispatcher must run outside a transaction");
        }
        int claimed = 0;
        while (claimed < maxPerPoll) {
            Optional<ClaimedOutboxEvent> next;
            try {
                next = retryExecutor.call(() -> events.claimNext(dispatchableTypes, LeaseTokens.next(),
                        leaseProperties.lease()).map(OutboxDispatcher::toEvent));
            } catch (RuntimeException failure) {
                // Not tied to an event (e.g. no connection): the rest of the round would fail the same way.
                log.warn("Outbox round stopped: no event could be claimed", failure);
                break;
            }
            if (next.isEmpty()) {
                break;
            }
            claimed++;
            dispatch(next.get());
        }
        return claimed;
    }

    private void dispatch(ClaimedOutboxEvent event) {
        MDC.put(CorrelationId.MDC_KEY, CorrelationId.resolve(event.correlationId()));
        try {
            handle(event);
        } finally {
            MDC.remove(CorrelationId.MDC_KEY);
        }
    }

    private void handle(ClaimedOutboxEvent event) {
        try {
            if (retryPolicy.attemptsExceeded(event.attemptCount())) {
                deadLetter(event, "Attempt " + event.attemptCount() + " exceeds the limit of "
                        + retryPolicy.maxAttempts() + ": earlier attempts ended without a result (lease expired)");
                return;
            }
            Optional<OutboxEventHandler> handler = handlers.handlerFor(event.type());
            if (handler.isEmpty()) {
                if (retryExecutor.call(() -> events.markProcessed(event.id(), event.leaseToken())) == 0) {
                    leaseLost(event);
                } else {
                    log.debug("Outbox event {} has no handler; marked PROCESSED", event);
                }
                return;
            }
            handler.get().handle(event);
            if (!event.isCompleted()) {
                throw new IllegalStateException("The handler returned without completing the event");
            }
            log.debug("Outbox event {} processed", event);
        } catch (OutboxLeaseLostException lost) {
            leaseLost(event);
        } catch (NonRetryableOutboxEventException permanent) {
            if (completedAnyway(event, permanent)) {
                return;
            }
            log.error("Outbox event {} failed permanently", event, permanent);
            recordFailure(event, () -> deadLetter(event, OutboxErrors.describe(permanent)));
        } catch (RuntimeException failure) {
            if (completedAnyway(event, failure)) {
                return;
            }
            recordFailure(event, () -> retryOrDeadLetter(event, failure));
        }
    }

    /** A handler that threw after its completing transaction committed: the event is done; nothing to record. */
    private static boolean completedAnyway(ClaimedOutboxEvent event, RuntimeException failure) {
        if (event.isCompleted()) {
            log.error("The handler of outbox event {} failed after completing it; the event stays PROCESSED", event,
                    failure);
            return true;
        }
        return false;
    }

    private void retryOrDeadLetter(ClaimedOutboxEvent event, RuntimeException failure) {
        String error = OutboxErrors.describe(failure);
        if (retryPolicy.isLastAttempt(event.attemptCount())) {
            log.error("Outbox event {} failed on its last attempt", event, failure);
            deadLetter(event, error);
            return;
        }
        Duration delay = retryPolicy.delayAfter(event.attemptCount());
        if (retryExecutor.call(() -> events.scheduleRetry(event.id(), event.leaseToken(), delay, error)) == 0) {
            leaseLost(event);
            return;
        }
        log.warn("Outbox event {} failed; next attempt in {}", event, delay, failure);
    }

    private void deadLetter(ClaimedOutboxEvent event, String error) {
        if (retryExecutor.call(() -> events.markDeadLetter(event.id(), event.leaseToken(), error)) == 0) {
            leaseLost(event);
            return;
        }
        meterRegistry.counter(DEAD_LETTER_METRIC).increment();
        log.error("Outbox event {} moved to DEAD_LETTER: {}", event, error);
    }

    /** Runs a failure write; if it fails too, the event stays leased and is claimed again after the lease. */
    private static void recordFailure(ClaimedOutboxEvent event, Runnable write) {
        try {
            write.run();
        } catch (RuntimeException failure) {
            log.error("The failure of outbox event {} could not be recorded; it is claimed again after its lease"
                    + " expires", event, failure);
        }
    }

    private void leaseLost(ClaimedOutboxEvent event) {
        meterRegistry.counter(LEASE_LOST_METRIC, "worker", "outbox").increment();
        log.warn("Lease of outbox event {} was lost; its result is discarded and its new owner handles it", event);
    }

    private static ClaimedOutboxEvent toEvent(ClaimedRow row) {
        return new ClaimedOutboxEvent(row.id(), OutboxEventType.ofEventName(row.eventType()), row.aggregateId(),
                row.schemaVersion(), row.payload(), row.correlationId(), row.attemptCount(), row.token());
    }
}
