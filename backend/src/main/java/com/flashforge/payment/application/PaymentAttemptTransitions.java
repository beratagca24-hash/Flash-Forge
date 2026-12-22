package com.flashforge.payment.application;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.flashforge.outbox.application.OutboxWriter;
import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.payment.domain.PaymentAttemptStatus;
import com.flashforge.payment.infrastructure.PaymentAttemptRepository;
import com.flashforge.payment.infrastructure.PaymentAttemptRepository.DispatchedAttempt;
import com.flashforge.payment.infrastructure.PaymentAttemptRepository.UnknownAttempt;

/**
 * The payment attempt's side of the payment transitions of {@code Architecture.md} §6.0 as the {@code OrderCreated}
 * handler applies them (PAY-002, §6.3): the dispatch record D0 and the outcomes T4 (succeeded), T5 (failed), T6
 * (unknown) and T7 (voided).
 *
 * <p>Every method runs inside the caller's transaction ({@link Propagation#MANDATORY}) and follows the
 * implementation rules of §6.0: the attempt changes through a conditional UPDATE whose WHERE clause is the guard,
 * the first statement of the transaction; when it changes no row the method writes nothing else and returns
 * {@code false} (a no-op for the handler); when it changes the row, the order, reservation and stock parts
 * ({@link OrderPaymentTransitions}) must each hit their row too, otherwise they throw and the caller's whole
 * transaction rolls back. Existing rows are locked in the order of §8: {@code payment_attempts} → {@code orders} →
 * {@code reservations} → ({@code customer_campaign_quotas}) → {@code inventory}; the outcome event is a new row,
 * and the caller completes its outbox event last.
 *
 * <p><b>The handler's guard is {@code status = 'PENDING'}</b> (§6.3, step 4). §6.0 lists {@code PENDING} and
 * {@code UNKNOWN} as sources of T4, T5 and T7 because reconciliation (PAY-003) applies them to {@code UNKNOWN}
 * attempts; an {@code UNKNOWN} attempt belongs to reconciliation, whose writes are fenced by its lease token
 * (§6.6), so the handler leaves it alone: its gate changes no row and the outcome is found by reconciliation's
 * {@code query} (§6.3, §6.5.2 rule 2; P-06). PAY-003 adds its own lease-guarded gate.
 */
@Service
public class PaymentAttemptTransitions {

    /** The source status of every handler transition (§6.3). */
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
     * T4: {@code PENDING} → {@code SUCCEEDED}; order and reservation {@code CONFIRMED}; stock sold; quota unchanged;
     * {@code PaymentSucceeded}.
     *
     * @return {@code true} if the transition was applied; {@code false} if the guard did not hold
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean succeed(UUID attemptId) {
        Optional<UUID> orderId = attempts.markTerminal(attemptId, PaymentAttemptStatus.SUCCEEDED, null,
                HANDLER_SOURCES);
        if (orderId.isEmpty()) {
            return false;
        }
        orders.confirm(orderId.get());
        outbox.append(OutboxEventType.PAYMENT_SUCCEEDED, attemptId,
                new PaymentOutcomePayloads.Succeeded(orderId.get(), attemptId));
        return true;
    }

    /**
     * T5: {@code PENDING} → {@code FAILED} with the provider's decline code; order {@code PAYMENT_FAILED},
     * reservation {@code RELEASED}; stock released once; (CAM-003) quota {@code -= q}; {@code PaymentFailed}.
     *
     * @return {@code true} if the transition was applied; {@code false} if the guard did not hold
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean fail(UUID attemptId, String failureCode) {
        Objects.requireNonNull(failureCode, "failureCode");
        Optional<UUID> orderId = attempts.markTerminal(attemptId, PaymentAttemptStatus.FAILED, failureCode,
                HANDLER_SOURCES);
        if (orderId.isEmpty()) {
            return false;
        }
        orders.release(orderId.get());
        outbox.append(OutboxEventType.PAYMENT_FAILED, attemptId,
                new PaymentOutcomePayloads.Failed(orderId.get(), attemptId, failureCode));
        return true;
    }

    /**
     * T7: {@code PENDING} → {@code VOIDED} (the provider answered {@code VOIDED}: the authorization was voided, no
     * money was taken); order {@code PAYMENT_FAILED}, reservation {@code RELEASED}; stock released once; (CAM-003)
     * quota {@code -= q}; {@code PaymentVoided}.
     *
     * @return {@code true} if the transition was applied; {@code false} if the guard did not hold
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markVoided(UUID attemptId) {
        Optional<UUID> orderId = attempts.markTerminal(attemptId, PaymentAttemptStatus.VOIDED, null,
                HANDLER_SOURCES);
        if (orderId.isEmpty()) {
            return false;
        }
        orders.release(orderId.get());
        outbox.append(OutboxEventType.PAYMENT_VOIDED, attemptId,
                new PaymentOutcomePayloads.Voided(orderId.get(), attemptId));
        return true;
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
        Optional<UnknownAttempt> unknown = attempts.markUnknown(attemptId, schedule.deadline(),
                schedule.firstCheckDelay(), HANDLER_SOURCES);
        if (unknown.isEmpty()) {
            return false;
        }
        outbox.append(OutboxEventType.PAYMENT_OUTCOME_UNKNOWN, attemptId,
                new PaymentOutcomePayloads.OutcomeUnknown(unknown.get().orderId(), attemptId,
                        UnknownReason.AUTHORIZE_TIMEOUT.name(), unknown.get().reconcileDeadlineAt()));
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
}
