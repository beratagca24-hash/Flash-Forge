package com.flashforge.payment.application;

import java.time.Duration;
import java.util.Collection;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.flashforge.outbox.application.OutboxWriter;
import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.payment.domain.PaymentAttemptStatus;
import com.flashforge.payment.infrastructure.PaymentAttemptRepository;
import com.flashforge.payment.infrastructure.PaymentAttemptRepository.DispatchedAttempt;
import com.flashforge.payment.infrastructure.PaymentAttemptRepository.StaleAttemptRow;
import com.flashforge.payment.infrastructure.PaymentAttemptRepository.UnknownAttempt;
import com.flashforge.shared.transaction.CommandTransaction;

/**
 * The payment attempt's side of the payment transitions of {@code Architecture.md} §6.0: the dispatch record D0
 * and the outcomes T4 (succeeded), T5 (failed), T6 (unknown) and T7 (voided) as the {@code OrderCreated} handler
 * applies them (PAY-002, §6.3); T4, T5 and T7 from {@code UNKNOWN} as reconciliation applies them under its lease
 * (PAY-003, §6.6); and T6', the recovery of a stale {@code PENDING} attempt (PAY-004, §6.5.2).
 *
 * <p>Every transition method runs inside the caller's transaction ({@link Propagation#MANDATORY}) and follows the
 * implementation rules of §6.0: the attempt changes through a conditional UPDATE whose WHERE clause is the guard,
 * the first statement of the transaction; when it changes no row the method writes nothing else and returns
 * {@code false} (a no-op for the handler, a lost lease for reconciliation); when it changes the row, the order,
 * reservation and stock parts ({@link OrderPaymentTransitions}) must each hit their row too, otherwise they throw
 * and the caller's whole transaction rolls back. Existing rows are locked in the order of §8:
 * {@code payment_attempts} → {@code orders} → {@code reservations} → ({@code customer_campaign_quotas}) →
 * {@code inventory}; the outcome event is a new row, and a handler completes its outbox event last. The one
 * exception is {@link #recoverNextStalePending}, a whole unit of work of the T6' worker in its own transaction.
 *
 * <p><b>Two gates, one effect.</b> The handler's gate is {@code status = 'PENDING'} (§6.3, step 4; P-06): an
 * {@code UNKNOWN} attempt belongs to reconciliation. Reconciliation's gate is {@code status = 'UNKNOWN' AND
 * locked_by = :leaseToken} (§6.6): only the current owner of the lease writes the outcome (ADR-010 §2). Both gates
 * lead to the same order, reservation, stock and event effects, so a transition means the same whoever applies it,
 * and since the two source statuses are disjoint, at most one of them can ever apply an outcome to an attempt.
 */
@Service
public class PaymentAttemptTransitions {

    /** The source status of every handler transition (§6.3); also the source of T6' (§6.5.2). */
    static final Set<PaymentAttemptStatus> HANDLER_SOURCES = EnumSet.of(PaymentAttemptStatus.PENDING);

    private final PaymentAttemptRepository attempts;
    private final OrderPaymentTransitions orders;
    private final OutboxWriter outbox;
    private final ReconciliationSchedule schedule;

    public PaymentAttemptTransitions(PaymentAttemptRepository attempts, OrderPaymentTransitions orders,
            OutboxWriter outbox, ReconciliationSchedule schedule) {
        this.attempts = attempts;
        this.orders = orders;
        this.outbox = outbox;
        this.schedule = schedule;
    }

    /**
     * The attempt part of D0 (§6.3, step 2): {@code authorization_started_at = COALESCE(authorization_started_at,
     * clock)}, {@code authorize_request_count + 1}, only while the attempt is {@code PENDING}. The caller renews its
     * outbox lease in the same transaction, after this statement (lock order {@code payment_attempts} →
     * {@code outbox_events}), and calls {@code authorize} only after the commit.
     *
     * @return what the {@code authorize} carries; empty if the attempt is not {@code PENDING} (or does not exist):
     *     then nothing changed and {@code authorize} must not be called
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<PaymentDispatch> recordDispatch(UUID attemptId) {
        return attempts.recordDispatch(Objects.requireNonNull(attemptId, "attemptId"), HANDLER_SOURCES)
                .map(PaymentAttemptTransitions::toDispatch);
    }

    /** Whether the attempt exists at all. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean exists(UUID attemptId) {
        return attempts.exists(attemptId);
    }

    /**
     * T4 by the handler: {@code PENDING} → {@code SUCCEEDED}; order and reservation {@code CONFIRMED}; stock sold;
     * quota unchanged; {@code PaymentSucceeded}.
     *
     * @return {@code true} if the transition was applied; {@code false} if the guard did not hold
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean succeed(UUID attemptId) {
        return succeeded(attemptId, attempts.markTerminal(attemptId, PaymentAttemptStatus.SUCCEEDED, null,
                HANDLER_SOURCES));
    }

    /**
     * T4 by reconciliation: {@code UNKNOWN} → {@code SUCCEEDED} while {@code leaseToken} owns the attempt, the
     * lease cleared; otherwise as {@link #succeed(UUID)}.
     *
     * @return {@code true} if the transition was applied; {@code false} if the lease was lost
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean succeed(UUID attemptId, String leaseToken) {
        return succeeded(attemptId, attempts.markTerminalLeased(attemptId, PaymentAttemptStatus.SUCCEEDED, null,
                leaseToken));
    }

    /**
     * T5 by the handler: {@code PENDING} → {@code FAILED} with the provider's decline code; order
     * {@code PAYMENT_FAILED}, reservation {@code RELEASED}; stock released once; (CAM-003) quota {@code -= q};
     * {@code PaymentFailed}.
     *
     * @return {@code true} if the transition was applied; {@code false} if the guard did not hold
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean fail(UUID attemptId, String failureCode) {
        Objects.requireNonNull(failureCode, "failureCode");
        return failed(attemptId, failureCode, attempts.markTerminal(attemptId, PaymentAttemptStatus.FAILED,
                failureCode, HANDLER_SOURCES));
    }

    /**
     * T5 by reconciliation: {@code UNKNOWN} → {@code FAILED} while {@code leaseToken} owns the attempt, the lease
     * cleared; otherwise as {@link #fail(UUID, String)}.
     *
     * @return {@code true} if the transition was applied; {@code false} if the lease was lost
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean fail(UUID attemptId, String failureCode, String leaseToken) {
        Objects.requireNonNull(failureCode, "failureCode");
        return failed(attemptId, failureCode, attempts.markTerminalLeased(attemptId, PaymentAttemptStatus.FAILED,
                failureCode, leaseToken));
    }

    /**
     * T7 by the handler: {@code PENDING} → {@code VOIDED} (the provider answered {@code VOIDED}: the authorization
     * was voided, no money was taken); order {@code PAYMENT_FAILED}, reservation {@code RELEASED}; stock released
     * once; (CAM-003) quota {@code -= q}; {@code PaymentVoided}.
     *
     * @return {@code true} if the transition was applied; {@code false} if the guard did not hold
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markVoided(UUID attemptId) {
        return voided(attemptId, attempts.markTerminal(attemptId, PaymentAttemptStatus.VOIDED, null,
                HANDLER_SOURCES));
    }

    /**
     * T7 by reconciliation: {@code UNKNOWN} → {@code VOIDED} while {@code leaseToken} owns the attempt, the lease
     * cleared; otherwise as {@link #markVoided(UUID)}. The provider's {@code VOIDED} is the evidence; there is no
     * deadline condition in the gate (ADR-006 §5).
     *
     * @return {@code true} if the transition was applied; {@code false} if the lease was lost
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markVoided(UUID attemptId, String leaseToken) {
        return voided(attemptId, attempts.markTerminalLeased(attemptId, PaymentAttemptStatus.VOIDED, null,
                leaseToken));
    }

    /**
     * T6: {@code PENDING} → {@code UNKNOWN} with {@code reconcile_deadline_at = clock + 15 min} and
     * {@code next_reconcile_at = clock + jitter(30 s)}; order, reservation and stock unchanged (the stock stays
     * reserved until a definite outcome, ADR-006); {@code PaymentOutcomeUnknown} with {@code AUTHORIZE_TIMEOUT}.
     *
     * @return {@code true} if the transition was applied; {@code false} if the guard did not hold (e.g. T6'
     *     already made the attempt {@code UNKNOWN}: no second {@code PaymentOutcomeUnknown}, P-06)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markUnknownAfterTimeout(UUID attemptId) {
        return unknown(attemptId, schedule.firstCheckDelay(), UnknownReason.AUTHORIZE_TIMEOUT);
    }

    /**
     * T6' ({@code Architecture.md} §6.5.2): {@code PENDING} with {@code authorization_started_at IS NOT NULL} →
     * {@code UNKNOWN} with {@code reconcile_deadline_at = clock + 15 min} and {@code next_reconcile_at = clock}
     * (reconciliation asks the provider at once); order, reservation and stock unchanged;
     * {@code PaymentOutcomeUnknown} with {@code STALE_PENDING}.
     *
     * @return {@code true} if the transition was applied; {@code false} if the guard did not hold (the attempt left
     *     {@code PENDING} meanwhile, or was never dispatched)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markUnknownAfterStalePending(UUID attemptId) {
        return unknown(attemptId, Duration.ZERO, UnknownReason.STALE_PENDING);
    }

    /**
     * One unit of work of the stale {@code PENDING} recovery worker (PAY-004, {@code Architecture.md} §6.5.2,
     * ADR-010 §1), in one READ COMMITTED transaction of its own: lock the dispatched {@code PENDING} attempt whose
     * dispatch started first, at least {@code threshold} ago ({@code FOR UPDATE SKIP LOCKED}), and apply T6' to
     * it. The row lock is held until commit: a D0 of the same attempt waits and then finds it {@code UNKNOWN}
     * (§6.5.2, race rule 1); while a D0 holds the row, the scan passes it over. Attempts that were never dispatched
     * are never selected (A0, §6.5.3).
     *
     * @param excluded attempts to pass over in this scan
     * @param onLocked told the locked attempt's ID and stored correlation ID (possibly {@code null}) before T6' is
     *     applied, inside the transaction: the caller knows which attempt a failure belongs to and can put the
     *     correlation ID in the MDC, which the {@code PaymentOutcomeUnknown} event then carries
     */
    @CommandTransaction
    public StaleRecoveryOutcome recoverNextStalePending(Duration threshold, Collection<UUID> excluded,
            BiConsumer<UUID, String> onLocked) {
        Optional<StaleAttemptRow> stale = attempts.lockNextStalePending(threshold, excluded);
        if (stale.isEmpty()) {
            return StaleRecoveryOutcome.NONE_DUE;
        }
        onLocked.accept(stale.get().id(), stale.get().correlationId());
        return markUnknownAfterStalePending(stale.get().id()) ? StaleRecoveryOutcome.RECOVERED
                : StaleRecoveryOutcome.UNCHANGED;
    }

    private boolean succeeded(UUID attemptId, Optional<UUID> orderId) {
        if (orderId.isEmpty()) {
            return false;
        }
        orders.confirm(orderId.get());
        outbox.append(OutboxEventType.PAYMENT_SUCCEEDED, attemptId,
                new PaymentOutcomePayloads.Succeeded(orderId.get(), attemptId));
        return true;
    }

    private boolean failed(UUID attemptId, String failureCode, Optional<UUID> orderId) {
        if (orderId.isEmpty()) {
            return false;
        }
        orders.release(orderId.get());
        outbox.append(OutboxEventType.PAYMENT_FAILED, attemptId,
                new PaymentOutcomePayloads.Failed(orderId.get(), attemptId, failureCode));
        return true;
    }

    private boolean voided(UUID attemptId, Optional<UUID> orderId) {
        if (orderId.isEmpty()) {
            return false;
        }
        orders.release(orderId.get());
        outbox.append(OutboxEventType.PAYMENT_VOIDED, attemptId,
                new PaymentOutcomePayloads.Voided(orderId.get(), attemptId));
        return true;
    }

    private boolean unknown(UUID attemptId, Duration firstCheckDelay, UnknownReason reason) {
        Optional<UnknownAttempt> unknown = attempts.markUnknown(attemptId, schedule.deadline(), firstCheckDelay,
                HANDLER_SOURCES);
        if (unknown.isEmpty()) {
            return false;
        }
        outbox.append(OutboxEventType.PAYMENT_OUTCOME_UNKNOWN, attemptId,
                new PaymentOutcomePayloads.OutcomeUnknown(unknown.get().orderId(), attemptId, reason.name(),
                        unknown.get().reconcileDeadlineAt()));
        return true;
    }

    private static PaymentDispatch toDispatch(DispatchedAttempt attempt) {
        return new PaymentDispatch(attempt.orderId(), attempt.amount(), attempt.currency());
    }

    /** {@code reason} of {@code PaymentOutcomeUnknown} (§6.9). */
    public enum UnknownReason {
        /** T6: the handler's {@code authorize} timed out, lost its response or got {@code PENDING}. */
        AUTHORIZE_TIMEOUT,
        /** T6' (PAY-004): a dispatched attempt stayed {@code PENDING} for 5 minutes. */
        STALE_PENDING
    }

    /** The result of one unit of work of the stale {@code PENDING} recovery. */
    public enum StaleRecoveryOutcome {
        /** No dispatched attempt is stale (or every stale one is locked or excluded). */
        NONE_DUE,
        /** T6' was applied. */
        RECOVERED,
        /** The locked attempt did not pass the gate; nothing changed. */
        UNCHANGED
    }
}
