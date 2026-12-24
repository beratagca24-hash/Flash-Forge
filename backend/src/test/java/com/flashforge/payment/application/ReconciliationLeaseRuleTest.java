package com.flashforge.payment.application;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import com.flashforge.payment.infrastructure.PaymentAttemptRepository;
import com.flashforge.shared.transaction.TransientDbRetryExecutor;
import com.flashforge.shared.worker.WorkerLeaseProperties;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;

/**
 * O-17 for the reconciliation worker (ADR-010 §3): every claim of an attempt covers one gateway call, so the
 * reconciler is not created if {@code lease < gateway timeout + worker statement_timeout + 5 s}. Defaults:
 * 3 + 15 + 5 = 23 s ≤ 30 s.
 */
class ReconciliationLeaseRuleTest {

    @Test
    void theDefaultLeaseCoversTheDefaultGatewayTimeout() {
        assertThatCode(() -> reconciler(new WorkerLeaseProperties(Duration.ofSeconds(30), Duration.ofSeconds(15)),
                Duration.ofSeconds(3))).doesNotThrowAnyException();
        assertThatCode(() -> reconciler(new WorkerLeaseProperties(Duration.ofSeconds(23), Duration.ofSeconds(15)),
                Duration.ofSeconds(3))).doesNotThrowAnyException();
    }

    @Test
    void o17ALeaseThatDoesNotCoverTheGatewayTimeoutIsRefused() {
        assertThatThrownBy(() -> reconciler(new WorkerLeaseProperties(Duration.ofSeconds(22), Duration.ofSeconds(15)),
                Duration.ofSeconds(3))).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("payment reconciliation").hasMessageContaining("= PT23S");
        assertThatThrownBy(() -> reconciler(new WorkerLeaseProperties(Duration.ofSeconds(30), Duration.ofSeconds(15)),
                Duration.ofSeconds(11))).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("external call timeout (PT11S)");
    }

    private static PaymentReconciler reconciler(WorkerLeaseProperties lease, Duration gatewayTimeout) {
        PaymentProperties properties = new PaymentProperties(new PaymentProperties.Gateway(gatewayTimeout),
                PaymentProperties.Reconciliation.of(Duration.ofMinutes(15), Duration.ofSeconds(30), 0.2),
                Duration.ofMinutes(5), new PaymentProperties.StalePendingRecovery(true, Duration.ofSeconds(30), 100));
        return new PaymentReconciler(mock(PaymentAttemptRepository.class), mock(PaymentAttemptTransitions.class),
                mock(PaymentGateway.class), new ReconciliationSchedule(properties.reconciliation(), () -> 0.5),
                mock(TransientDbRetryExecutor.class), mock(PlatformTransactionManager.class), lease, properties,
                new SimpleMeterRegistry(), ObservationRegistry.NOOP);
    }
}
