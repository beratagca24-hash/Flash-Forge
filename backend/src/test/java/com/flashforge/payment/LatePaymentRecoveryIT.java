package com.flashforge.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.RepeatedTest;

import com.flashforge.outbox.application.ClaimedOutboxEvent;
import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.payment.application.PaymentGateway;
import com.flashforge.payment.application.PaymentGateway.Authorization;
import com.flashforge.payment.application.PaymentGateway.AuthorizationStatus;
import com.flashforge.payment.application.PaymentInitiationHandler;
import com.flashforge.paymentsimulator.ChaosPaymentGateway.Fault;
import com.flashforge.support.InvariantAssertions.StockSnapshot;
import com.flashforge.support.Repetitions;
import com.flashforge.support.WorkerThread;

/**
 * Requests that reach the provider late, end to end through handler, outbox and reconciliation (PAY-003): the void
 * tombstone refuses an {@code authorize} that arrives after it (P-03), and requests with the same
 * {@code paymentAttemptId} from the handler, the redelivery and the reconciliation after {@code NOT_FOUND} produce
 * one payment and one decision, whatever order they arrive in (P-09 (b)).
 */
class LatePaymentRecoveryIT extends ReconciliationTestSupport {

    /**
     * P-03: the handler's {@code authorize} is held on the network → T6. The deadline passes; reconciliation voids
     * (no record → {@code VOIDED} tombstone) → T7, stock released once. Then the held {@code authorize} reaches the
     * provider: it is refused with {@code VOIDED}; the provider never authorizes the attempt.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void p03AnAuthorizeThatArrivesAfterTheVoidIsRefused() {
        PendingOrder order = pendingOrder(2);
        chaos.inject(Fault.DELAY_REQUEST);
        runRound(applicationDispatcher);
        chaos.clear();
        assertThat(attemptStatus(order.attemptId())).isEqualTo("UNKNOWN");
        passDeadline(order.attemptId());
        SpyGateway spy = new SpyGateway(gateway);

        runReconciliation(reconcilerWith(spy));

        assertThat(spy.voids()).isEqualTo(1);
        assertThat(spy.queries()).isZero();
        assertThat(spy.authorizes()).isZero();
        assertThat(attemptStatus(order.attemptId())).isEqualTo("VOIDED");
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(10, 0));

        chaos.releaseDelayedRequests();

        assertThat(chaos.delayedResponses()).hasSize(1);
        assertThat(chaos.delayedResponses().getFirst().join())
                .isEqualTo(new Authorization(AuthorizationStatus.VOIDED, null));
        assertThat(simulatedPayments()).isEqualTo(1);
        assertThat(simulatedPayment(order.attemptId())).containsEntry("status", "VOIDED")
                .containsEntry("authorize_calls", 1).containsEntry("amount", null);
        assertThat(attemptStatus(order.attemptId())).isEqualTo("VOIDED");
        assertThat(orderStatus(order.orderId())).isEqualTo("PAYMENT_FAILED");
        assertThat(paymentEvents(order.attemptId(), OutboxEventType.PAYMENT_VOIDED)).isEqualTo(1);
        assertThat(paymentEvents(order.attemptId(), OutboxEventType.PAYMENT_SUCCEEDED)).isZero();
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(10, 0));
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * P-09 (b): three requests with the same ID. The handler's request is held on the network and the worker dies;
     * the redelivery's request is held as well → T6; reconciliation's {@code query} answers {@code NOT_FOUND} (none
     * has arrived), so it authorizes again → T4. Then both held requests arrive: they get the recorded decision. One
     * row at the provider with three requests, one T4, one {@code PaymentSucceeded}, the stock sold once.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void p09bThreeRequestsWithTheSameIdMakeOnePayment() {
        PendingOrder order = pendingOrder(1);
        chaos.inject(Fault.DELAY_REQUEST);
        ClaimedOutboxEvent claim = claimOrderCreated();
        PaymentInitiationHandler dyingHandler = handlerWith(new DyingGateway(gateway));
        assertThatThrownBy(() -> WorkerThread.call(workerTaskScheduler, () -> {
            dyingHandler.handle(claim);
            return null;
        })).isInstanceOf(SimulatedCrash.class);
        assertThat(attempt(order.attemptId())).containsEntry("status", "PENDING")
                .containsEntry("authorize_request_count", 1);

        expireLease(order.eventId());
        runRound(applicationDispatcher);
        chaos.clear();
        assertThat(attempt(order.attemptId())).containsEntry("status", "UNKNOWN")
                .containsEntry("authorize_request_count", 2);
        assertThat(simulatedPayments()).isZero();

        makeDue(order.attemptId());
        SpyGateway spy = new SpyGateway(gateway);
        runReconciliation(reconcilerWith(spy));

        assertThat(spy.queries()).isEqualTo(1);
        assertThat(spy.authorizes()).isEqualTo(1);
        assertThat(attempt(order.attemptId())).containsEntry("status", "SUCCEEDED")
                .containsEntry("authorize_request_count", 3);

        chaos.releaseDelayedRequests();

        assertThat(chaos.delayedResponses()).hasSize(2);
        for (CompletableFuture<Object> response : chaos.delayedResponses()) {
            assertThat(response.join()).isEqualTo(new Authorization(AuthorizationStatus.SUCCEEDED, null));
        }
        assertThat(simulatedPayments()).isEqualTo(1);
        assertThat(simulatedPayment(order.attemptId())).containsEntry("status", "SUCCEEDED")
                .containsEntry("authorize_calls", 3);
        assertThat(attemptStatus(order.attemptId())).isEqualTo("SUCCEEDED");
        assertThat(paymentEvents(order.attemptId(), OutboxEventType.PAYMENT_SUCCEEDED)).isEqualTo(1);
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(9, 0));
        invariantAssertions.assertAllStateInvariants();
    }

    /** Sends the {@code authorize} and then dies, whatever the request's fate: nothing is recorded. */
    private static final class DyingGateway implements PaymentGateway {

        private final PaymentGateway delegate;

        DyingGateway(PaymentGateway delegate) {
            this.delegate = delegate;
        }

        @Override
        public Authorization authorize(UUID paymentAttemptId, BigDecimal amount, String currency) {
            try {
                delegate.authorize(paymentAttemptId, amount, currency);
            } catch (RuntimeException ignored) {
                // The worker dies right after sending; the answer (here: a timeout) is never read.
            }
            throw new SimulatedCrash();
        }

        @Override
        public Query query(UUID paymentAttemptId) {
            return delegate.query(paymentAttemptId);
        }

        @Override
        public VoidResult voidAuthorization(UUID paymentAttemptId) {
            return delegate.voidAuthorization(paymentAttemptId);
        }
    }
}
