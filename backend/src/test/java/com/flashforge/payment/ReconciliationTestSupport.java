package com.flashforge.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.beans.factory.annotation.Autowired;

import com.flashforge.payment.application.ClaimedAttempt;
import com.flashforge.payment.application.PaymentGateway;
import com.flashforge.payment.application.PaymentReconciler;
import com.flashforge.payment.application.ReconciliationResult;
import com.flashforge.payment.application.ReconciliationSchedule;
import com.flashforge.payment.application.StalePendingRecoveryWorker;
import com.flashforge.payment.infrastructure.PaymentAttemptRepository;
import com.flashforge.paymentsimulator.PaymentSimulator.Scenario;
import com.flashforge.support.WorkerThread;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Timer;

/**
 * Shared fixtures of the recovery tests (PAY-003, PAY-004, OUT-005). Besides the pending order of
 * {@link PaymentTestSupport}, an order can be put in the state T6 leaves (attempt {@code UNKNOWN}, dispatched, with
 * its schedule and its {@code PaymentOutcomeUnknown} event; {@code OrderCreated} processed), with the deadline in the
 * future or already passed, and the provider can be given any state for the attempt. Every invariant of
 * {@link com.flashforge.support.InvariantAssertions} holds for these fixtures. Reconcilers can be built on a spy
 * gateway that counts the calls per operation and runs test hooks; times are relative to the database clock.
 */
public abstract class ReconciliationTestSupport extends PaymentTestSupport {

    @Autowired
    protected PaymentReconciler applicationReconciler;

    @Autowired
    protected StalePendingRecoveryWorker stalePendingRecovery;

    @Autowired
    protected PaymentAttemptRepository attemptRepository;

    @Autowired
    protected ReconciliationSchedule reconciliationSchedule;

    /** A pending order whose attempt T6 made {@code UNKNOWN}; the provider has no record of it yet. */
    protected PendingOrder unknownOrder(int quantity, boolean deadlinePassed) {
        PendingOrder order = pendingOrder(quantity);
        makeUnknown(order, deadlinePassed);
        return order;
    }

    /**
     * Writes what D0 + T6 leave: attempt {@code UNKNOWN}, dispatched two minutes ago once, due for reconciliation
     * now, deadline in 14 minutes or one second ago; its {@code PaymentOutcomeUnknown} ({@code AUTHORIZE_TIMEOUT},
     * already processed); {@code OrderCreated} processed. Stock, order and reservation stay as T2 left them.
     */
    protected void makeUnknown(PendingOrder order, boolean deadlinePassed) {
        int changed = jdbcClient.sql("""
                        UPDATE payment_attempts
                           SET status = 'UNKNOWN',
                               authorization_started_at = clock_timestamp() - interval '2 minutes',
                               authorize_request_count = 1,
                               reconcile_deadline_at = CASE WHEN :passed THEN clock_timestamp() - interval '1 second'
                                                            ELSE clock_timestamp() + interval '14 minutes' END,
                               next_reconcile_at = clock_timestamp() - interval '2 seconds'
                         WHERE id = :id AND status = 'PENDING'
                        """).param("id", order.attemptId()).param("passed", deadlinePassed).update();
        assertThat(changed).as("a PENDING attempt to make UNKNOWN").isEqualTo(1);
        jdbcClient.sql("""
                        UPDATE outbox_events SET status = 'PROCESSED', attempt_count = 1, processed_at = clock_timestamp()
                         WHERE id = :id
                        """).param("id", order.eventId()).update();
        jdbcClient.sql("""
                        INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, schema_version, payload,
                                                   status, attempt_count, processed_at)
                        SELECT gen_random_uuid(), 'PAYMENT', id, 'PaymentOutcomeUnknown', 1,
                               jsonb_build_object('orderId', order_id::text, 'paymentAttemptId', id::text,
                                                  'reason', 'AUTHORIZE_TIMEOUT', 'reconcileDeadlineAt',
                                                  reconcile_deadline_at::text),
                               'PROCESSED', 1, clock_timestamp()
                          FROM payment_attempts WHERE id = :id
                        """).param("id", order.attemptId()).update();
    }

    /** The provider decides the attempt now, as a first {@code authorize} with this scenario would. */
    protected void providerDecides(PendingOrder order, Scenario scenario) {
        simulator.overrideScenario(order.attemptId(), scenario, null);
        simulator.authorize(order.attemptId(), order.amount(), "TRY");
    }

    /** The provider has a {@code VOIDED} tombstone for the attempt. */
    protected void providerVoided(PendingOrder order) {
        simulator.voidPayment(order.attemptId());
    }

    /** Makes the attempt due for reconciliation again, relative to the database clock. */
    protected void makeDue(UUID attemptId) {
        jdbcClient.sql("UPDATE payment_attempts SET next_reconcile_at = clock_timestamp() - interval '1 second'"
                + " WHERE id = :id").param("id", attemptId).update();
    }

    /** Moves the deadline of an {@code UNKNOWN} attempt into the past (and its next check with it). */
    protected void passDeadline(UUID attemptId) {
        jdbcClient.sql("""
                        UPDATE payment_attempts
                           SET reconcile_deadline_at = clock_timestamp() - interval '1 second',
                               next_reconcile_at = clock_timestamp() - interval '2 seconds'
                         WHERE id = :id AND status = 'UNKNOWN'
                        """).param("id", attemptId).update();
    }

    /** Moves the lease of a leased attempt into the past, relative to the database clock. */
    protected void expireAttemptLease(UUID attemptId) {
        int changed = jdbcClient.sql("""
                        UPDATE payment_attempts SET locked_at = clock_timestamp() - interval '31 seconds',
                               locked_until = clock_timestamp() - interval '1 second'
                         WHERE id = :id AND locked_by IS NOT NULL
                        """).param("id", attemptId).update();
        assertThat(changed).as("a leased attempt to expire").isEqualTo(1);
    }

    /** Moves the first dispatch of the attempt {@code minutes} into the past (T6' fixture). */
    protected void dispatchedMinutesAgo(UUID attemptId, int minutes) {
        jdbcClient.sql("""
                        UPDATE payment_attempts
                           SET authorization_started_at = clock_timestamp() - make_interval(mins => :minutes)
                         WHERE id = :id AND authorization_started_at IS NOT NULL
                        """).param("id", attemptId).param("minutes", minutes).update();
    }

    /** Makes a {@code RETRY_SCHEDULED} or {@code PENDING} event due now. */
    protected void makeEventDue(UUID eventId) {
        jdbcClient.sql("UPDATE outbox_events SET next_attempt_at = clock_timestamp() - interval '1 second'"
                + " WHERE id = :id").param("id", eventId).update();
    }

    protected PaymentReconciler reconcilerWith(PaymentGateway paymentGateway) {
        return new PaymentReconciler(attemptRepository, transitions, paymentGateway, reconciliationSchedule,
                retryExecutor, transactionManager, leaseProperties, paymentProperties, meterRegistry,
                observationRegistry);
    }

    protected int runReconciliation(PaymentReconciler reconciler) {
        return WorkerThread.call(workerTaskScheduler, reconciler::runOnce);
    }

    protected int runStalePendingRecovery() {
        return WorkerThread.call(workerTaskScheduler, stalePendingRecovery::runOnce);
    }

    protected ClaimedAttempt claimAttempt(PaymentReconciler reconciler) {
        return WorkerThread.call(workerTaskScheduler, () -> reconciler.claimNext().orElseThrow());
    }

    protected ReconciliationResult reconcile(PaymentReconciler reconciler, ClaimedAttempt attempt) {
        return WorkerThread.call(workerTaskScheduler, () -> reconciler.reconcile(attempt));
    }

    protected Map<String, Object> reconcileRow(UUID attemptId) {
        return jdbcClient.sql("""
                        SELECT status, locked_by, locked_at, locked_until, reconcile_attempts, last_reconcile_error,
                               authorize_request_count,
                               next_reconcile_at <= reconcile_deadline_at AS before_deadline,
                               EXTRACT(EPOCH FROM next_reconcile_at - updated_at) AS next_check_seconds,
                               next_reconcile_at = reconcile_deadline_at AS at_deadline
                          FROM payment_attempts WHERE id = :id
                        """).param("id", attemptId).query().singleRow();
    }

    protected double reconciliationLeaseLostCount() {
        Counter counter = meterRegistry.find("flashforge.worker.lease.lost").tag("worker", "reconciliation")
                .counter();
        return counter == null ? 0 : counter.count();
    }

    /** How many reconciliations the {@code flashforge.payment.reconciliation} observation recorded (OPS-003). */
    protected double reconciliationObservations(String phase, String outcome) {
        Timer timer = meterRegistry.find("flashforge.payment.reconciliation").tag("phase", phase)
                .tag("outcome", outcome).tag("error", "none").timer();
        return timer == null ? 0 : timer.count();
    }

    protected double reauthorizeCount() {
        Counter counter = meterRegistry.find("flashforge.payment.reauthorize").counter();
        return counter == null ? 0 : counter.count();
    }

    protected double staleRecoveredCount() {
        Counter counter = meterRegistry.find("flashforge.payment.stale.pending.recovered").counter();
        return counter == null ? 0 : counter.count();
    }

    /** The number of {@code UNKNOWN} attempts past their deadline: the overdue query of §6.10. */
    protected long overdueCount() {
        return jdbcClient.sql("""
                        SELECT count(*) FROM payment_attempts
                         WHERE status = 'UNKNOWN' AND reconcile_deadline_at < clock_timestamp()
                        """).query(Long.class).single();
    }

    /**
     * A gateway around the application's that counts every call per operation, can replace the answer of
     * {@code query} (a stale answer of an old owner, R-15), and runs test hooks right before each call and right
     * after each answer.
     */
    protected static final class SpyGateway implements PaymentGateway {

        private final PaymentGateway delegate;
        private final AtomicInteger queries = new AtomicInteger();
        private final AtomicInteger authorizes = new AtomicInteger();
        private final AtomicInteger voids = new AtomicInteger();
        private volatile Query stubbedQuery;
        private volatile Runnable beforeCall = () -> {
        };
        private volatile Runnable afterAnswer = () -> {
        };

        public SpyGateway(PaymentGateway delegate) {
            this.delegate = delegate;
        }

        /** Answers every {@code query} with {@code answer} instead of asking the provider. */
        public SpyGateway answeringQueryWith(Query answer) {
            this.stubbedQuery = answer;
            return this;
        }

        public SpyGateway beforeCall(Runnable hook) {
            this.beforeCall = hook;
            return this;
        }

        public SpyGateway afterAnswer(Runnable hook) {
            this.afterAnswer = hook;
            return this;
        }

        public int queries() {
            return queries.get();
        }

        public int authorizes() {
            return authorizes.get();
        }

        public int voids() {
            return voids.get();
        }

        public int calls() {
            return queries() + authorizes() + voids();
        }

        @Override
        public Authorization authorize(UUID paymentAttemptId, BigDecimal amount, String currency) {
            beforeCall.run();
            authorizes.incrementAndGet();
            try {
                return delegate.authorize(paymentAttemptId, amount, currency);
            } finally {
                afterAnswer.run();
            }
        }

        @Override
        public Query query(UUID paymentAttemptId) {
            beforeCall.run();
            queries.incrementAndGet();
            try {
                return stubbedQuery != null ? stubbedQuery : delegate.query(paymentAttemptId);
            } finally {
                afterAnswer.run();
            }
        }

        @Override
        public VoidResult voidAuthorization(UUID paymentAttemptId) {
            beforeCall.run();
            voids.incrementAndGet();
            try {
                return delegate.voidAuthorization(paymentAttemptId);
            } finally {
                afterAnswer.run();
            }
        }
    }
}
