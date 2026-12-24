package com.flashforge.payment.application;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.flashforge.payment.application.PaymentGateway.Authorization;
import com.flashforge.payment.application.PaymentGateway.Query;
import com.flashforge.payment.application.PaymentGateway.VoidResult;
import com.flashforge.payment.infrastructure.PaymentAttemptRepository;
import com.flashforge.payment.infrastructure.PaymentAttemptRepository.ClaimedAttemptRow;
import com.flashforge.shared.correlation.CorrelationId;
import com.flashforge.shared.error.FailureDescriptions;
import com.flashforge.shared.observability.Observations;
import com.flashforge.shared.transaction.TransientDbRetryExecutor;
import com.flashforge.shared.worker.LeaseTokens;
import com.flashforge.shared.worker.WorkerLeaseProperties;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;

/**
 * The reconciliation worker (PAY-003, {@code Architecture.md} §6.6, ADR-006 §6a/§7, ADR-010): finds the definite
 * outcome of {@code UNKNOWN} attempts by asking the payment provider with the attempt's own ID, and applies it
 * with the same transitions the {@code OrderCreated} handler uses (T4, T5, T7), or reschedules the attempt (R1).
 * The stock of an {@code UNKNOWN} attempt is never released without a definite answer from the provider.
 *
 * <p>A round ({@link #runOnce()}) repeats claim → reconcile until no attempt is due or {@code max-per-poll} attempts
 * were claimed. Every claim is one statement that leases exactly one attempt with a new token
 * ({@link PaymentAttemptRepository#claimNextDue}); there is no batch claim. Per attempt ({@link #reconcile}):
 * <ol>
 *   <li>Right before each external call the lease is renewed, guarded by the token and the lease's expiry
 *       (ADR-010 §3; no heartbeat). If the renewal changes no row, the lease is lost: no call is made and nothing
 *       more is written.</li>
 *   <li>Before the deadline: {@code query}. {@code NOT_FOUND} is not a decision (§6.6.1): the lease is renewed
 *       again, counting the request ({@code authorize_request_count + 1}), and {@code authorize} is sent again with
 *       the same ID, amount and currency; the provider keeps one record per ID (ADR-008 §5a). After the deadline:
 *       {@code void}, which leaves a tombstone that refuses any late {@code authorize}.</li>
 *   <li>The answer is applied by the mapping of §6.6: {@code SUCCEEDED} / {@code ALREADY_SUCCEEDED} → T4,
 *       {@code FAILED} / {@code ALREADY_FAILED} → T5, {@code VOIDED} → T7, in one READ COMMITTED transaction whose
 *       gate is {@code status = 'UNKNOWN' AND locked_by = :token}; anything else (provider {@code PENDING}, timeout,
 *       error, {@code INVALID_REQUEST}) → R1 with {@code last_reconcile_error}. Every write carries the token; a
 *       write that changes no row means the lease was lost, and the result is discarded.</li>
 * </ol>
 * Calls to the provider are never made inside a database transaction. There is no limit on the number of checks or
 * voids: reaching a count never releases stock (§6.6).
 *
 * <p>Each attempt is its own unit of work: its stored correlation ID, or a new one if it has none, is in the MDC
 * while it is reconciled (ADR-010 §5) and travels with the provider calls; it is removed afterwards. Counters:
 * {@code flashforge_worker_lease_lost_total{worker="reconciliation"}} and
 * {@code flashforge_payment_reauthorize_total} (§13; read through {@code /actuator/metrics}, OPS-002).
 *
 * <p>Each reconciliation of an attempt is an observation {@value #RECONCILE_OBSERVATION} (OPS-003, OPS-004): a span
 * and the timer {@code flashforge_payment_reconciliation_seconds_count{phase, outcome}}, {@code phase} =
 * {@code query} (before the deadline) or {@code void} (after it), {@code outcome} = the {@link ReconciliationResult}
 * in lower case, or {@code error}. From the worker it is the root of a new trace; from the manual trigger (OPS-005)
 * it is a child of the Admin's request.
 *
 * <p>The lease must cover one provider call (ADR-010 §3): the constructor checks {@code flashforge.worker.lease ≥
 * flashforge.payment.gateway.timeout + worker statement_timeout + 5 s}, so the application does not start
 * otherwise. Call {@link #runOnce()} outside a transaction on a worker scheduler thread, so that it uses the worker
 * connection pool; the schedule is set up in {@code PaymentWorkersConfiguration}.
 */
public class PaymentReconciler {

    /** {@code flashforge_worker_lease_lost_total} (Architecture.md §13), tagged {@code worker=reconciliation}. */
    static final String LEASE_LOST_METRIC = "flashforge.worker.lease.lost";

    /** {@code flashforge_payment_reauthorize_total} (Architecture.md §13). */
    static final String REAUTHORIZE_METRIC = "flashforge.payment.reauthorize";

    /** One observation per reconciliation of an attempt. */
    static final String RECONCILE_OBSERVATION = "flashforge.payment.reconciliation";

    /** {@code payment_attempts.last_reconcile_error} is VARCHAR(500). */
    static final int MAX_ERROR_LENGTH = 500;

    private static final Logger log = LoggerFactory.getLogger(PaymentReconciler.class);

    private final PaymentAttemptRepository attempts;
    private final PaymentAttemptTransitions transitions;
    private final PaymentGateway gateway;
    private final ReconciliationSchedule schedule;
    private final TransientDbRetryExecutor retryExecutor;
    private final TransactionTemplate transaction;
    private final Duration lease;
    private final int maxPerPoll;
    private final MeterRegistry meterRegistry;
    private final ObservationRegistry observations;

    public PaymentReconciler(PaymentAttemptRepository attempts, PaymentAttemptTransitions transitions,
            PaymentGateway gateway, ReconciliationSchedule schedule, TransientDbRetryExecutor retryExecutor,
            PlatformTransactionManager transactionManager, WorkerLeaseProperties leaseProperties,
            PaymentProperties properties, MeterRegistry meterRegistry, ObservationRegistry observations) {
        this.attempts = Objects.requireNonNull(attempts, "attempts");
        this.transitions = Objects.requireNonNull(transitions, "transitions");
        this.gateway = Objects.requireNonNull(gateway, "gateway");
        this.schedule = Objects.requireNonNull(schedule, "schedule");
        this.retryExecutor = Objects.requireNonNull(retryExecutor, "retryExecutor");
        this.transaction = new TransactionTemplate(Objects.requireNonNull(transactionManager, "transactionManager"));
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        leaseProperties.requireCovers(properties.gateway().timeout(), "payment reconciliation");
        this.lease = leaseProperties.lease();
        this.maxPerPoll = properties.reconciliation().maxPerPoll();
        this.meterRegistry = Objects.requireNonNull(meterRegistry, "meterRegistry");
        this.observations = Objects.requireNonNull(observations, "observations");
        // Registered at 0, so both counters are visible before their first event (OPS-002).
        meterRegistry.counter(LEASE_LOST_METRIC, "worker", "reconciliation");
        meterRegistry.counter(REAUTHORIZE_METRIC);
    }

    /**
     * One round. Must be called outside a transaction.
     *
     * @return how many attempts were claimed
     */
    public int runOnce() {
        requireNoTransaction();
        int claimed = 0;
        while (claimed < maxPerPoll) {
            Optional<ClaimedAttempt> next;
            try {
                next = claimNext();
            } catch (RuntimeException failure) {
                // Not tied to an attempt (e.g. no connection): the rest of the round would fail the same way.
                log.warn("Reconciliation round stopped: no payment attempt could be claimed", failure);
                break;
            }
            if (next.isEmpty()) {
                break;
            }
            claimed++;
            MDC.put(CorrelationId.MDC_KEY, CorrelationId.resolve(next.get().correlationId()));
            try {
                reconcile(next.get());
            } catch (RuntimeException failure) {
                log.error("Reconciliation of {} failed; it keeps its lease and is claimed again when the lease"
                        + " expires", next.get(), failure);
            } finally {
                MDC.remove(CorrelationId.MDC_KEY);
            }
        }
        return claimed;
    }

    /**
     * The claim of §6.6: leases the {@code UNKNOWN} attempt due first, with a new token, in one statement. Must be
     * called outside a transaction.
     *
     * @return the claimed attempt, or empty if none is due
     */
    public Optional<ClaimedAttempt> claimNext() {
        requireNoTransaction();
        return retryExecutor.call(() -> attempts.claimNextDue(LeaseTokens.next(), lease))
                .map(PaymentReconciler::toClaimed);
    }

    /**
     * Reconciles one claimed attempt: provider calls outside any transaction, each after a token-guarded renewal,
     * then the outcome transition or R1, guarded by the token. Must be called outside a transaction, with the
     * attempt's correlation ID in the MDC if it should travel with the calls.
     *
     * @return what was achieved; {@link ReconciliationResult#LEASE_LOST} if another claim took the attempt over
     */
    public ReconciliationResult reconcile(ClaimedAttempt attempt) {
        requireNoTransaction();
        Observation observation = Observation.createNotStarted(RECONCILE_OBSERVATION, observations)
                .contextualName("payment reconciliation")
                .lowCardinalityKeyValue("phase", attempt.deadlinePassed() ? "void" : "query")
                .highCardinalityKeyValue("flashforge.payment.attempt.id", attempt.id().toString())
                .start();
        try (Observation.Scope scope = observation.openScope()) {
            ReconciliationResult result =
                    attempt.deadlinePassed() ? voidAfterDeadline(attempt) : queryBeforeDeadline(attempt);
            observation.lowCardinalityKeyValue(Observations.OUTCOME, result.name().toLowerCase(Locale.ROOT));
            return result;
        } catch (RuntimeException | Error failure) {
            observation.lowCardinalityKeyValue(Observations.OUTCOME, Observations.ERROR);
            observation.error(failure);
            throw failure;
        } finally {
            observation.stop();
        }
    }

    private ReconciliationResult queryBeforeDeadline(ClaimedAttempt attempt) {
        if (!renewLease(attempt, false)) {
            return leaseLost(attempt, "before query");
        }
        Query answer;
        try {
            answer = gateway.query(attempt.id());
        } catch (RuntimeException noAnswer) {
            return reschedule(attempt, "query: " + describe(noAnswer));
        }
        log.info("Query of {} answered {}", attempt, answer.status());
        return switch (answer.status()) {
            case SUCCEEDED -> apply(attempt, ReconciliationResult.SUCCEEDED,
                    () -> transitions.succeed(attempt.id(), attempt.leaseToken()));
            case FAILED -> apply(attempt, ReconciliationResult.FAILED,
                    () -> transitions.fail(attempt.id(), answer.failureCode(), attempt.leaseToken()));
            case VOIDED -> apply(attempt, ReconciliationResult.VOIDED,
                    () -> transitions.markVoided(attempt.id(), attempt.leaseToken()));
            case PENDING -> reschedule(attempt, "query answered PENDING");
            case NOT_FOUND -> authorizeAgain(attempt);
        };
    }

    /** §6.6.1: before the deadline, {@code NOT_FOUND} → the same ID, amount and currency once more. */
    private ReconciliationResult authorizeAgain(ClaimedAttempt attempt) {
        if (!renewLease(attempt, true)) {
            return leaseLost(attempt, "before authorize");
        }
        meterRegistry.counter(REAUTHORIZE_METRIC).increment();
        Authorization answer;
        try {
            answer = gateway.authorize(attempt.id(), attempt.amount(), attempt.currency());
        } catch (RuntimeException noAnswer) {
            return reschedule(attempt, "authorize after NOT_FOUND: " + describe(noAnswer));
        }
        log.info("Authorize of {} after NOT_FOUND answered {}", attempt, answer.status());
        return switch (answer.status()) {
            case SUCCEEDED -> apply(attempt, ReconciliationResult.SUCCEEDED,
                    () -> transitions.succeed(attempt.id(), attempt.leaseToken()));
            case FAILED -> apply(attempt, ReconciliationResult.FAILED,
                    () -> transitions.fail(attempt.id(), answer.failureCode(), attempt.leaseToken()));
            case VOIDED -> apply(attempt, ReconciliationResult.VOIDED,
                    () -> transitions.markVoided(attempt.id(), attempt.leaseToken()));
            case PENDING -> reschedule(attempt, "authorize after NOT_FOUND answered PENDING");
            case INVALID_REQUEST -> {
                // Must never happen: every authorize of an attempt carries its stored amount and currency.
                log.error("CRITICAL: the payment provider refused the authorize of {} as INVALID_REQUEST (amount or"
                        + " currency differ from its first request); the attempt stays UNKNOWN", attempt);
                yield reschedule(attempt, "authorize after NOT_FOUND answered INVALID_REQUEST: amount or currency"
                        + " differ from the first request");
            }
        };
    }

    private ReconciliationResult voidAfterDeadline(ClaimedAttempt attempt) {
        if (!renewLease(attempt, false)) {
            return leaseLost(attempt, "before void");
        }
        VoidResult answer;
        try {
            answer = gateway.voidAuthorization(attempt.id());
        } catch (RuntimeException noAnswer) {
            return reschedule(attempt, "void: " + describe(noAnswer));
        }
        log.info("Void of {} answered {}", attempt, answer.status());
        return switch (answer.status()) {
            case VOIDED -> apply(attempt, ReconciliationResult.VOIDED,
                    () -> transitions.markVoided(attempt.id(), attempt.leaseToken()));
            case ALREADY_SUCCEEDED -> apply(attempt, ReconciliationResult.SUCCEEDED,
                    () -> transitions.succeed(attempt.id(), attempt.leaseToken()));
            case ALREADY_FAILED -> apply(attempt, ReconciliationResult.FAILED,
                    () -> transitions.fail(attempt.id(), answer.failureCode(), attempt.leaseToken()));
        };
    }

    /** The token- and expiry-guarded renewal right before an external call. */
    private boolean renewLease(ClaimedAttempt attempt, boolean countsAuthorize) {
        return retryExecutor.call(() -> attempts.renewLease(attempt.id(), attempt.leaseToken(), lease,
                countsAuthorize)) == 1;
    }

    /** The outcome transaction: the lease-guarded attempt gate first, then order, reservation, stock and event. */
    private ReconciliationResult apply(ClaimedAttempt attempt, ReconciliationResult result,
            BooleanSupplier transition) {
        boolean applied;
        try {
            applied = retryExecutor.call(() -> Boolean.TRUE.equals(transaction.execute(
                    status -> transition.getAsBoolean())));
        } catch (RuntimeException failure) {
            log.error("The provider's answer for {} ({}) could not be recorded; the attempt is rescheduled", attempt,
                    result, failure);
            return reschedule(attempt, "recording " + result + " failed: " + describe(failure));
        }
        if (!applied) {
            return leaseLost(attempt, "before recording " + result);
        }
        log.info("{}: {} applied", attempt, result);
        return result;
    }

    /** R1, guarded by the token; also releases the lease. */
    private ReconciliationResult reschedule(ClaimedAttempt attempt, String error) {
        String lastError = FailureDescriptions.truncate(error.replaceAll("\\p{Cntrl}", " "), MAX_ERROR_LENGTH);
        Duration delay = schedule.retryDelay(attempt.reconcileAttempts() + 1);
        Duration voidRetryDelay = schedule.voidRetryDelay();
        Optional<Instant> next;
        try {
            next = retryExecutor.call(() -> attempts.reschedule(attempt.id(), attempt.leaseToken(), delay,
                    voidRetryDelay, lastError));
        } catch (RuntimeException failure) {
            log.error("{} could not be rescheduled; it keeps its lease and is claimed again when the lease expires",
                    attempt, failure);
            return ReconciliationResult.NOT_RECORDED;
        }
        if (next.isEmpty()) {
            return leaseLost(attempt, "before rescheduling");
        }
        log.info("{} has no definite outcome ({}); next check at {}", attempt, lastError, next.get());
        return ReconciliationResult.STILL_UNKNOWN;
    }

    private ReconciliationResult leaseLost(ClaimedAttempt attempt, String when) {
        meterRegistry.counter(LEASE_LOST_METRIC, "worker", "reconciliation").increment();
        log.warn("Lease of {} was lost {}; nothing more is called or written, its new owner reconciles it",
                attempt, when);
        return ReconciliationResult.LEASE_LOST;
    }

    private static String describe(Throwable failure) {
        return FailureDescriptions.describe(failure, MAX_ERROR_LENGTH);
    }

    private static void requireNoTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Reconciliation calls the payment provider and must run outside a"
                    + " transaction");
        }
    }

    /** Also used by the manual trigger (OPS-005), whose claim returns the same row. */
    static ClaimedAttempt toClaimed(ClaimedAttemptRow row) {
        return new ClaimedAttempt(row.id(), row.amount(), row.currency(), row.reconcileAttempts(),
                row.reconcileDeadlineAt(), row.deadlinePassed(), row.correlationId(), row.token());
    }
}
