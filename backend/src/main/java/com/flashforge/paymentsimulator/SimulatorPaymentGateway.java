package com.flashforge.paymentsimulator;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import org.slf4j.MDC;
import org.springframework.scheduling.concurrent.CustomizableThreadFactory;

import com.flashforge.payment.application.PaymentGateway;
import com.flashforge.payment.application.PaymentOutcomeUnknownException;
import com.flashforge.payment.application.PaymentRequestNotSentException;
import com.flashforge.shared.correlation.CorrelationId;

/**
 * The core's {@link PaymentGateway} on the in-process payment simulator: the "client" side of the simulated network
 * (PAY-001, ADR-008 §9).
 *
 * <p>Each call runs on the client's own small thread pool and the caller waits at most the client timeout
 * ({@code flashforge.payment.gateway.timeout}, 3 s). On a timeout the caller stops waiting while the simulator may
 * still finish the operation in the background — the in-process counterpart of a lost response. The outcome is
 * classified the way {@link PaymentGateway} documents:
 * <ul>
 *   <li>the request never started (the queue was full, or it was still waiting for a thread when the caller gave
 *       up; a request that has not started can no longer start) → {@link PaymentRequestNotSentException};</li>
 *   <li>the request started but did not answer in time, or failed inside the simulator →
 *       {@link PaymentOutcomeUnknownException}: the simulator may have committed a decision.</li>
 * </ul>
 * The caller's correlation ID is set in the MDC of the thread that runs the request (the in-process
 * {@code X-Correlation-ID} header, O-11) and removed afterwards. The simulator uses only its own connection pool, so
 * these threads never touch a core pool.
 */
public class SimulatorPaymentGateway implements PaymentGateway, AutoCloseable {

    private final PaymentSimulator simulator;
    private final ExecutorService executor;
    private final Duration timeout;
    private final Duration latency;

    /**
     * @param timeout the client timeout of one call; positive
     * @param latency the simulated network delay before a request reaches the simulator; zero for none
     * @param threads the calls that run at once
     * @param queueCapacity the calls that may wait for a thread
     */
    public SimulatorPaymentGateway(PaymentSimulator simulator, Duration timeout, Duration latency, int threads,
            int queueCapacity) {
        this(simulator, new ThreadPoolExecutor(threads, threads, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(queueCapacity), daemonThreads()), timeout, latency);
    }

    SimulatorPaymentGateway(PaymentSimulator simulator, ExecutorService executor, Duration timeout,
            Duration latency) {
        this.simulator = Objects.requireNonNull(simulator, "simulator");
        this.executor = Objects.requireNonNull(executor, "executor");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        this.latency = Objects.requireNonNull(latency, "latency");
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout must be positive, was " + timeout);
        }
    }

    @Override
    public Authorization authorize(UUID paymentAttemptId, BigDecimal amount, String currency) {
        return call("authorize", paymentAttemptId, () -> simulator.authorize(paymentAttemptId, amount, currency));
    }

    @Override
    public Query query(UUID paymentAttemptId) {
        return call("query", paymentAttemptId, () -> simulator.query(paymentAttemptId));
    }

    @Override
    public VoidResult voidAuthorization(UUID paymentAttemptId) {
        return call("void", paymentAttemptId, () -> simulator.voidPayment(paymentAttemptId));
    }

    /** The client timeout of one call. */
    public Duration timeout() {
        return timeout;
    }

    /** Stops the client's threads; requests still running are interrupted. */
    @Override
    public void close() {
        executor.shutdownNow();
    }

    private <T> T call(String operation, UUID paymentAttemptId, Supplier<T> request) {
        Objects.requireNonNull(paymentAttemptId, "paymentAttemptId");
        // Whoever sets it first decides: the request (it starts) or the caller (it gave up before the start).
        AtomicBoolean started = new AtomicBoolean();
        CompletableFuture<T> response = new CompletableFuture<>();
        String correlationId = MDC.get(CorrelationId.MDC_KEY);
        try {
            executor.execute(() -> {
                if (!started.compareAndSet(false, true)) {
                    return;
                }
                send(correlationId, request, response);
            });
        } catch (RejectedExecutionException full) {
            throw new PaymentRequestNotSentException("The " + operation + " request of payment attempt "
                    + paymentAttemptId + " was not sent: the gateway client is saturated", full);
        }
        try {
            return response.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException timedOut) {
            throw gaveUp(operation, paymentAttemptId, started, "no response within " + timeout, timedOut);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw gaveUp(operation, paymentAttemptId, started, "the caller was interrupted", interrupted);
        } catch (ExecutionException failed) {
            throw new PaymentOutcomeUnknownException("The " + operation + " request of payment attempt "
                    + paymentAttemptId + " failed at the provider", failed.getCause());
        }
    }

    private <T> void send(String correlationId, Supplier<T> request, CompletableFuture<T> response) {
        if (correlationId != null) {
            MDC.put(CorrelationId.MDC_KEY, correlationId);
        }
        try {
            if (!latency.isZero()) {
                TimeUnit.MILLISECONDS.sleep(latency.toMillis());
            }
            response.complete(request.get());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            response.completeExceptionally(interrupted);
        } catch (RuntimeException failure) {
            response.completeExceptionally(failure);
        } finally {
            MDC.remove(CorrelationId.MDC_KEY);
        }
    }

    private static RuntimeException gaveUp(String operation, UUID paymentAttemptId, AtomicBoolean started,
            String reason, Exception cause) {
        if (started.compareAndSet(false, true)) {
            return new PaymentRequestNotSentException("The " + operation + " request of payment attempt "
                    + paymentAttemptId + " was not sent: " + reason + " before it could start", cause);
        }
        return new PaymentOutcomeUnknownException("The " + operation + " request of payment attempt "
                + paymentAttemptId + " has an unknown outcome: " + reason, cause);
    }

    private static CustomizableThreadFactory daemonThreads() {
        CustomizableThreadFactory threads = new CustomizableThreadFactory("flashforge-payment-gateway-");
        threads.setDaemon(true);
        return threads;
    }
}
