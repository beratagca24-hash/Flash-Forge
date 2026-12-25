package com.flashforge.chaos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.OffsetDateTime;
import java.util.concurrent.Future;

import org.junit.jupiter.api.RepeatedTest;

import com.flashforge.outbox.application.ClaimedOutboxEvent;
import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.payment.application.PaymentInitiationHandler;
import com.flashforge.support.InvariantAssertions.StockSnapshot;
import com.flashforge.support.Repetitions;
import com.flashforge.support.WorkerThread;

/**
 * Workers that die in the middle of a unit of work, against a real PostgreSQL (TEST-009, {@code TestingStrategy.md}
 * §8). A gate trigger stops the worker's transaction at its last write, with every earlier write of the unit done
 * (checked on {@code pg_locks}); then {@code pg_terminate_backend} kills its session, as the death of the process or
 * of its connection would. PostgreSQL rolls the unit back; a restarted worker, or another one once the lease has
 * expired, does the work exactly once. No {@code Thread.sleep}: the test waits on {@code pg_stat_activity}.
 */
class WorkerCrashIT extends ChaosTestSupport {

    /**
     * The expiry worker dies in T3 after it set the reservation {@code EXPIRED} and released stock and quota, while
     * it writes the {@code ReservationExpired} event. Nothing of the unit stays: the reservation is {@code ACTIVE},
     * stock and quota held, no event; the poll counts a failure. The restarted worker expires the reservation once,
     * a further poll finds nothing: one release, one event.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void anExpiryWorkerKilledMidUnitLeavesNothingAndTheRestartedWorkerReleasesTheStockOnce() {
        DueReservation reservation = dueReservation(2);
        double failedPollsBefore = expiryRuns("failure");
        chaosDb.installGate("outbox_events", "INSERT", "NEW.event_type = 'ReservationExpired'");

        Future<Integer> poll = WorkerThread.submit(workerTaskScheduler, expiryWorker::runOnce);
        int worker = chaosDb.awaitGatedBackend();
        assertThat(chaosDb.tablesWrittenBy(worker))
                .contains("reservations", "inventory", "customer_campaign_quotas", "outbox_events");
        chaosDb.terminate(worker);

        assertThat(WorkerThread.await(poll, 60)).isZero();
        assertThat(expiryRuns("failure")).isEqualTo(failedPollsBefore + 1);
        assertThat(reservationStatus(reservation.reservationId())).isEqualTo("ACTIVE");
        assertThat(stock(reservation.productId())).isEqualTo(new StockSnapshot(STOCK, 2));
        assertThat(invariantAssertions.quotaHeld(reservation.campaignId(), reservation.productId(),
                reservation.customerId())).isEqualTo(2);
        assertThat(expiredEvents(reservation.reservationId())).isZero();
        assertAllInvariants();

        chaosDb.removeGate();
        assertThat(runExpiry()).isEqualTo(1);
        assertThat(runExpiry()).isZero();

        assertThat(reservationStatus(reservation.reservationId())).isEqualTo("EXPIRED");
        assertThat(stock(reservation.productId())).isEqualTo(new StockSnapshot(STOCK, 0));
        assertThat(invariantAssertions.quotaHeld(reservation.campaignId(), reservation.productId(),
                reservation.customerId())).isZero();
        assertThat(expiredEvents(reservation.reservationId())).isEqualTo(1);
        assertAllInvariants();
    }

    /**
     * The payment handler dies inside its outcome transaction: {@code authorize} answered {@code SUCCEEDED} and T4
     * has written attempt, order, reservation and stock when its session is killed at the {@code PaymentSucceeded}
     * insert. The handler is called directly, so nothing of the dispatcher runs afterwards, as after a process
     * death: the event keeps the dead worker's lease. T4 is rolled back entirely; nobody takes the event over before
     * the lease expires; then a dispatcher claims it, D0 runs again with the same ID, the provider returns its
     * recorded decision and T4 is applied once: one payment, one {@code PaymentSucceeded}, stock sold once.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void aPaymentHandlerKilledInItsOutcomeTransactionIsTakenOverAfterItsLeaseAndPaysOnce() {
        PendingOrder order = pendingOrder(2);
        ClaimedOutboxEvent claim = claimOrderCreated();
        PaymentInitiationHandler handler = handlerWith(gateway);
        chaosDb.installGate("outbox_events", "INSERT", "NEW.event_type = 'PaymentSucceeded'");

        Future<Void> handling = WorkerThread.submit(workerTaskScheduler, () -> {
            handler.handle(claim);
            return null;
        });
        int worker = chaosDb.awaitGatedBackend();
        assertThat(chaosDb.tablesWrittenBy(worker))
                .contains("payment_attempts", "orders", "reservations", "inventory", "outbox_events");
        chaosDb.terminate(worker);
        assertThatThrownBy(() -> WorkerThread.await(handling, 60)).isInstanceOf(RuntimeException.class);
        chaosDb.removeGate();

        OffsetDateTime firstDispatch = authorizationStartedAt(order.attemptId());
        assertThat(attempt(order.attemptId())).containsEntry("status", "PENDING")
                .containsEntry("authorize_request_count", 1);
        assertThat(orderStatus(order.orderId())).isEqualTo("PENDING_PAYMENT");
        assertThat(reservationStatus(order.reservationId())).isEqualTo("PAYMENT_PENDING");
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(STOCK, 2));
        assertThat(paymentEvents(order.attemptId(), OutboxEventType.PAYMENT_SUCCEEDED)).isZero();
        assertThat(event(order.eventId())).containsEntry("status", "PROCESSING")
                .containsEntry("locked_by", claim.leaseToken());
        assertThat(simulatedPayment(order.attemptId())).containsEntry("status", "SUCCEEDED")
                .containsEntry("authorize_calls", 1);
        assertAllInvariants();

        assertThat(runRound(applicationDispatcher)).as("no takeover while the lease lasts").isZero();
        expireLease(order.eventId());
        runRound(applicationDispatcher);

        assertThat(attempt(order.attemptId())).containsEntry("status", "SUCCEEDED")
                .containsEntry("authorize_request_count", 2);
        assertThat(authorizationStartedAt(order.attemptId())).isEqualTo(firstDispatch);
        assertThat(orderStatus(order.orderId())).isEqualTo("CONFIRMED");
        assertThat(paymentEvents(order.attemptId(), OutboxEventType.PAYMENT_SUCCEEDED)).isEqualTo(1);
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(STOCK - 2, 0));
        assertThat(event(order.eventId())).containsEntry("status", "PROCESSED").containsEntry("attempt_count", 2);
        assertThat(simulatedPayments()).isEqualTo(1);
        assertThat(simulatedPayment(order.attemptId())).containsEntry("status", "SUCCEEDED")
                .containsEntry("authorize_calls", 2);
        assertAllInvariants();
    }
}
