package com.flashforge.shared.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/** OPS-002: the refresh of the database-backed gauges, without a database. */
class GaugeRefreshWorkerTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    @Test
    void aCachedGaugeIsZeroUntilSetAndThenReportsItsValue() {
        CachedGauge gauge = CachedGauge.register(registry, "test.age.seconds", "test", "seconds");

        assertThat(registry.get("test.age.seconds").gauge().value()).isZero();
        gauge.set(42.5);

        assertThat(registry.get("test.age.seconds").gauge().value()).isEqualTo(42.5);
        assertThat(registry.get("test.age.seconds").gauge().getId().getBaseUnit()).isEqualTo("seconds");
    }

    /** A failing refresh keeps the previous value of its gauges and does not stop the others. */
    @Test
    void aFailingRefreshKeepsThePreviousValueAndTheOthersAreStillRefreshed() {
        CachedGauge failing = CachedGauge.register(registry, "test.failing", "test", null);
        CachedGauge working = CachedGauge.register(registry, "test.working", "test", null);
        AtomicInteger round = new AtomicInteger();
        DatabaseGauges first = () -> {
            if (round.get() > 1) {
                throw new QueryTimeoutException("statement timeout");
            }
            failing.set(7);
        };
        DatabaseGauges second = () -> working.set(round.get());
        GaugeRefreshWorker worker = new GaugeRefreshWorker(List.of(first, second));

        round.set(1);
        assertThat(worker.runOnce()).isEqualTo(2);
        round.set(2);
        assertThat(worker.runOnce()).isEqualTo(1);

        assertThat(registry.get("test.failing").gauge().value()).isEqualTo(7);
        assertThat(registry.get("test.working").gauge().value()).isEqualTo(2);
    }

    @Test
    void refusesToRunInsideATransaction() {
        GaugeRefreshWorker worker = new GaugeRefreshWorker(List.of());
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(worker::runOnce).isInstanceOf(IllegalStateException.class);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void theRefreshIntervalMustBePositive() {
        assertThat(new GaugeRefreshProperties(true, Duration.ofSeconds(15)).interval()).hasSeconds(15);
        assertThatThrownBy(() -> new GaugeRefreshProperties(true, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GaugeRefreshProperties(true, Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
