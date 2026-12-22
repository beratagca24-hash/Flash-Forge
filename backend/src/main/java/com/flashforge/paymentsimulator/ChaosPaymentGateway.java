package com.flashforge.paymentsimulator;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.slf4j.MDC;

import com.flashforge.payment.application.PaymentGateway;
import com.flashforge.payment.application.PaymentOutcomeUnknownException;
import com.flashforge.payment.application.PaymentRequestNotSentException;
import com.flashforge.shared.correlation.CorrelationId;

/**
 * Network faults in front of the gateway, for tests only (PAY-001, ADR-008 §8, {@code Architecture.md} §6.7: chaos
 * decorator, test profile). Network failures are not simulator states; this decorator produces them:
 * <ul>
 *   <li>{@link Fault#DROP_REQUEST}: the request never reaches the simulator (connection refused) →
 *       {@link PaymentRequestNotSentException}.</li>
 *   <li>{@link Fault#DROP_RESPONSE}: the simulator processes and commits the request, the response is lost → the
 *       client sees a timeout ({@link PaymentOutcomeUnknownException}).</li>
 *   <li>{@link Fault#DELAY_REQUEST}: the request is held on the network past the client timeout → the client sees a
 *       timeout at once; the request reaches the simulator only when the test calls
 *       {@link #releaseDelayedRequests()}, and its (unread) response is kept in {@link #delayedResponses()}.</li>
 * </ul>
 * A fault applies to every call (authorize, query, void) until {@link #clear()}; the test decides when, so no
 * timing is involved. Tests call {@link #reset()} afterwards.
 */
public class ChaosPaymentGateway implements PaymentGateway {

    private static final Duration DELAYED_REQUEST_DRAIN = Duration.ofSeconds(30);

    private final PaymentGateway delegate;
    private final AtomicReference<Fault> fault = new AtomicReference<>();
    private final AtomicReference<CountDownLatch> delayGate = new AtomicReference<>(new CountDownLatch(1));
    private final List<CompletableFuture<Object>> delayed = new CopyOnWriteArrayList<>();

    public ChaosPaymentGateway(PaymentGateway delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    /** Applies {@code fault} to every following call until {@link #clear()}. */
    public void inject(Fault fault) {
        this.fault.set(Objects.requireNonNull(fault, "fault"));
    }

    /** Calls go through unchanged again; requests already delayed stay delayed. */
    public void clear() {
        fault.set(null);
    }

    /** Lets every delayed request reach the simulator now. */
    public void releaseDelayedRequests() {
        delayGate.getAndSet(new CountDownLatch(1)).countDown();
    }

    /** The responses of the delayed requests, in the order the requests were made; nobody else reads them. */
    public List<CompletableFuture<Object>> delayedResponses() {
        return List.copyOf(delayed);
    }

    /**
     * Clears the fault, lets the delayed requests through and waits until they are done, so that none reaches the
     * simulator later, e.g. during another test.
     */
    public void reset() {
        clear();
        releaseDelayedRequests();
        for (CompletableFuture<Object> response : delayed) {
            try {
                response.handle((value, failure) -> null).get(DELAYED_REQUEST_DRAIN.toSeconds(), TimeUnit.SECONDS);
            } catch (Exception notDone) {
                throw new IllegalStateException("A delayed payment request did not finish", notDone);
            }
        }
        delayed.clear();
    }

    @Override
    public Authorization authorize(UUID paymentAttemptId, BigDecimal amount, String currency) {
        return apply("authorize", paymentAttemptId, () -> delegate.authorize(paymentAttemptId, amount, currency));
    }

    @Override
    public Query query(UUID paymentAttemptId) {
        return apply("query", paymentAttemptId, () -> delegate.query(paymentAttemptId));
    }

    @Override
    public VoidResult voidAuthorization(UUID paymentAttemptId) {
        return apply("void", paymentAttemptId, () -> delegate.voidAuthorization(paymentAttemptId));
    }

    private <T> T apply(String operation, UUID paymentAttemptId, Supplier<T> call) {
        Fault current = fault.get();
        if (current == null) {
            return call.get();
        }
        String request = "The " + operation + " request of payment attempt " + paymentAttemptId;
        switch (current) {
            case DROP_REQUEST -> throw new PaymentRequestNotSentException(request + " was dropped (chaos"
                    + " DROP_REQUEST): connection refused");
            case DROP_RESPONSE -> {
                call.get();
                throw new PaymentOutcomeUnknownException(request + " was processed but its response was lost (chaos"
                        + " DROP_RESPONSE)");
            }
            case DELAY_REQUEST -> {
                delay(call);
                throw new PaymentOutcomeUnknownException(request + " timed out; it is still on its way (chaos"
                        + " DELAY_REQUEST)");
            }
            default -> throw new IllegalStateException("Unknown fault " + current);
        }
    }

    private void delay(Supplier<?> call) {
        CountDownLatch gate = delayGate.get();
        String correlationId = MDC.get(CorrelationId.MDC_KEY);
        CompletableFuture<Object> response = new CompletableFuture<>();
        delayed.add(response);
        Thread.ofVirtual().name("payment-chaos-delayed-request").start(() -> {
            if (correlationId != null) {
                MDC.put(CorrelationId.MDC_KEY, correlationId);
            }
            try {
                gate.await();
                response.complete(call.get());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                response.completeExceptionally(interrupted);
            } catch (RuntimeException failure) {
                response.completeExceptionally(failure);
            } finally {
                MDC.remove(CorrelationId.MDC_KEY);
            }
        });
    }

    /** The network faults of ADR-008 §8. */
    public enum Fault {
        DROP_REQUEST, DELAY_REQUEST, DROP_RESPONSE
    }
}
