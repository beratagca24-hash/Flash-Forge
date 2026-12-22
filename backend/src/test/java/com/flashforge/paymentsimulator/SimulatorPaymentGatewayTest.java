package com.flashforge.paymentsimulator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import com.flashforge.payment.application.PaymentGateway.Authorization;
import com.flashforge.payment.application.PaymentGateway.AuthorizationStatus;
import com.flashforge.payment.application.PaymentOutcomeUnknownException;
import com.flashforge.payment.application.PaymentRequestNotSentException;
import com.flashforge.shared.correlation.CorrelationId;

/**
 * The gateway client's timeout and the classification of a call without a response (PAY-001, ADR-008 §9, O-12):
 * a request that started but did not answer in time, or failed inside the simulator, has an unknown outcome; a
 * request that never started (queue full, or still queued when the caller gave up — it then never starts) was not
 * sent. The simulator is a mock that the test blocks with latches; timeouts are 200 ms.
 */
class SimulatorPaymentGatewayTest {

    private static final UUID ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final BigDecimal AMOUNT = new BigDecimal("10.00");
    private static final Duration TIMEOUT = Duration.ofMillis(200);
    private static final Authorization SUCCEEDED = new Authorization(AuthorizationStatus.SUCCEEDED, null);

    private PaymentSimulator simulator;
    private final CountDownLatch release = new CountDownLatch(1);

    @BeforeEach
    void setUp() {
        simulator = mock(PaymentSimulator.class);
    }

    @AfterEach
    void tearDown() {
        release.countDown();
        MDC.clear();
    }

    @Test
    void returnsTheSimulatorsAnswer() {
        when(simulator.authorize(ID, AMOUNT, "TRY")).thenReturn(SUCCEEDED);

        try (SimulatorPaymentGateway gateway = gateway(Executors.newSingleThreadExecutor())) {
            assertThat(gateway.authorize(ID, AMOUNT, "TRY")).isEqualTo(SUCCEEDED);
        }
    }

    /** Started but no answer within the timeout: the simulator may still decide → unknown outcome, not "not sent". */
    @Test
    void aRequestThatStartedButDidNotAnswerInTimeHasAnUnknownOutcome() {
        CountDownLatch started = new CountDownLatch(1);
        when(simulator.authorize(ID, AMOUNT, "TRY")).thenAnswer(invocation -> {
            started.countDown();
            release.await();
            return SUCCEEDED;
        });

        try (SimulatorPaymentGateway gateway = gateway(Executors.newSingleThreadExecutor())) {
            assertThatThrownBy(() -> gateway.authorize(ID, AMOUNT, "TRY"))
                    .isInstanceOf(PaymentOutcomeUnknownException.class).hasMessageContaining("no response within");
            assertThat(started.getCount()).isZero();
        }
    }

    /**
     * Still queued when the caller gave up: "not sent", and the queued request never reaches the simulator, so
     * the answer cannot be wrong afterwards.
     */
    @Test
    void aRequestStillQueuedWhenTheCallerGaveUpIsNotSentAndNeverStarts() throws Exception {
        UUID blocking = UUID.randomUUID();
        when(simulator.authorize(blocking, AMOUNT, "TRY")).thenAnswer(invocation -> {
            release.await();
            return SUCCEEDED;
        });
        ExecutorService oneThread = Executors.newSingleThreadExecutor();
        try (SimulatorPaymentGateway gateway = gateway(oneThread)) {
            assertThatThrownBy(() -> gateway.authorize(blocking, AMOUNT, "TRY"))
                    .isInstanceOf(PaymentOutcomeUnknownException.class);

            assertThatThrownBy(() -> gateway.authorize(ID, AMOUNT, "TRY"))
                    .isInstanceOf(PaymentRequestNotSentException.class).hasMessageContaining("before it could start");

            release.countDown();
            oneThread.shutdown();
            assertThat(oneThread.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
            verify(simulator, times(0)).authorize(ID, AMOUNT, "TRY");
        }
    }

    /** A full queue rejects the request at once: "not sent". */
    @Test
    void aRequestThatFindsTheQueueFullIsNotSent() {
        when(simulator.authorize(any(), any(), any())).thenAnswer(invocation -> {
            release.await();
            return SUCCEEDED;
        });
        ThreadPoolExecutor tiny = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(1));
        try (SimulatorPaymentGateway gateway = new SimulatorPaymentGateway(simulator, tiny, Duration.ofSeconds(30),
                Duration.ZERO)) {
            tiny.execute(() -> awaitRelease());
            tiny.execute(() -> awaitRelease());

            assertThatThrownBy(() -> gateway.authorize(ID, AMOUNT, "TRY"))
                    .isInstanceOf(PaymentRequestNotSentException.class).hasMessageContaining("saturated");
        }
    }

    /** A failure inside the simulator is an error response: the outcome is unknown (never assumed "not sent"). */
    @Test
    void aFailureInsideTheSimulatorHasAnUnknownOutcome() {
        when(simulator.authorize(ID, AMOUNT, "TRY")).thenThrow(new IllegalStateException("database down"));

        try (SimulatorPaymentGateway gateway = gateway(Executors.newSingleThreadExecutor())) {
            assertThatThrownBy(() -> gateway.authorize(ID, AMOUNT, "TRY"))
                    .isInstanceOf(PaymentOutcomeUnknownException.class).hasMessageContaining("failed at the provider")
                    .hasRootCauseMessage("database down");
        }
    }

    /** The caller's correlation ID is in the MDC of the request's thread while it runs, and removed afterwards. */
    @Test
    void theCorrelationIdIsSetOnTheRequestThreadAndRemovedAfterwards() throws Exception {
        AtomicReference<String> seen = new AtomicReference<>();
        when(simulator.authorize(ID, AMOUNT, "TRY")).thenAnswer(invocation -> {
            seen.set(MDC.get(CorrelationId.MDC_KEY));
            return SUCCEEDED;
        });
        ExecutorService oneThread = Executors.newSingleThreadExecutor();
        try (SimulatorPaymentGateway gateway = gateway(oneThread)) {
            MDC.put(CorrelationId.MDC_KEY, "corr-client");
            gateway.authorize(ID, AMOUNT, "TRY");

            assertThat(seen.get()).isEqualTo("corr-client");
            assertThat(oneThread.submit(() -> MDC.get(CorrelationId.MDC_KEY)).get(10, TimeUnit.SECONDS)).isNull();
        }
    }

    @Test
    void rejectsANonPositiveTimeout() {
        assertThatThrownBy(() -> new SimulatorPaymentGateway(simulator, Executors.newSingleThreadExecutor(),
                Duration.ZERO, Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
    }

    private SimulatorPaymentGateway gateway(ExecutorService executor) {
        return new SimulatorPaymentGateway(simulator, executor, TIMEOUT, Duration.ZERO);
    }

    private void awaitRelease() {
        try {
            release.await();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
