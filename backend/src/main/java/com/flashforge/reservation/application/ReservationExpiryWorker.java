package com.flashforge.reservation.application;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

import com.flashforge.reservation.application.ReservationTransitions.ExpiryOutcome;
import com.flashforge.shared.correlation.CorrelationId;
import com.flashforge.shared.transaction.TransientDbRetryExecutor;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * The expiry worker (RES-004, {@code Architecture.md} §6.4): releases the stock of reservations whose time ran
 * out (T3). It never touches a reservation in any other state, {@code PAYMENT_PENDING} included.
 *
 * <p>A poll ({@link #runOnce()}) processes due reservations one by one, each in its own transaction
 * ({@link ReservationTransitions#expireNextDue}), until none is left or {@code batch-size} reservations were
 * claimed. Several workers, also on other instances, can poll at once: {@code SKIP LOCKED} gives each
 * reservation to one of them, and the T3 gate makes a late second attempt a no-op.
 *
 * <p>A transaction that the database aborted with a retryable error is run again ({@link
 * TransientDbRetryExecutor}). A reservation that still fails is logged and passed over for the rest of the
 * poll, so it does not block the others; the next poll tries it again.
 *
 * <p>Each reservation is its own unit of work with a new correlation ID in the MDC (ADR-010 §5); the
 * {@code ReservationExpired} event carries it. The ID is removed from the MDC afterwards. Every committed expiry
 * counts {@code flashforge_reservation_expired_total} ({@code Architecture.md} §13, OPS-002).
 *
 * <p>Call {@link #runOnce()} on a worker scheduler thread, so that it uses the worker connection pool; its
 * schedule is set up in {@link ReservationExpiryConfiguration}.
 */
@Component
public class ReservationExpiryWorker {

    /** {@code flashforge_reservation_expired_total} (Architecture.md §13). */
    static final String EXPIRED_METRIC = "flashforge.reservation.expired";

    private static final Logger log = LoggerFactory.getLogger(ReservationExpiryWorker.class);

    private final ReservationTransitions transitions;
    private final TransientDbRetryExecutor retryExecutor;
    private final ReservationExpiryProperties properties;
    private final Counter expiredCounter;

    public ReservationExpiryWorker(ReservationTransitions transitions, TransientDbRetryExecutor retryExecutor,
            ReservationExpiryProperties properties, MeterRegistry meterRegistry) {
        this.transitions = transitions;
        this.retryExecutor = retryExecutor;
        this.properties = properties;
        this.expiredCounter = Counter.builder(EXPIRED_METRIC)
                .description("Reservations whose time ran out and whose stock was released (T3)")
                .register(meterRegistry);
    }

    /**
     * One poll. Must be called outside a transaction.
     *
     * @return how many reservations expired
     */
    public int runOnce() {
        Set<UUID> failed = new HashSet<>();
        int expired = 0;
        for (int claims = 0; claims < properties.batchSize(); claims++) {
            AtomicReference<UUID> claimed = new AtomicReference<>();
            MDC.put(CorrelationId.MDC_KEY, CorrelationId.generate());
            try {
                List<UUID> excluded = List.copyOf(failed);
                ExpiryOutcome outcome = retryExecutor.call(() -> {
                    claimed.set(null);
                    return transitions.expireNextDue(excluded, claimed::set);
                });
                if (outcome == ExpiryOutcome.NONE_DUE) {
                    break;
                }
                if (outcome == ExpiryOutcome.EXPIRED) {
                    expired++;
                    expiredCounter.increment();
                    log.debug("Reservation {} expired", claimed.get());
                }
            } catch (RuntimeException failure) {
                UUID reservationId = claimed.get();
                if (reservationId == null) {
                    // Not tied to a reservation (e.g. no connection): the rest of the poll would fail the same way.
                    log.warn("Expiry poll stopped: no reservation could be claimed", failure);
                    break;
                }
                failed.add(reservationId);
                log.error("Reservation {} could not be expired; skipped for the rest of this poll", reservationId,
                        failure);
            } finally {
                MDC.remove(CorrelationId.MDC_KEY);
            }
        }
        return expired;
    }
}
