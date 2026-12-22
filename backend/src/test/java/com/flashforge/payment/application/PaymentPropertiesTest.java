package com.flashforge.payment.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * {@code flashforge.payment.*} bound by the configuration class the application uses: the defaults of
 * {@code Architecture.md} §6.6 (ADR-006, ADR-010), and no start with an unusable value.
 */
class PaymentPropertiesTest {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner().withUserConfiguration(PaymentConfiguration.class);

    @Test
    void theDefaultsAreAThreeSecondTimeoutAndAFifteenMinuteDeadline() {
        contextRunner.run(context -> {
            PaymentProperties properties = context.getBean(PaymentProperties.class);
            assertThat(properties.gateway().timeout()).isEqualTo(Duration.ofSeconds(3));
            assertThat(properties.reconciliation().deadline()).isEqualTo(Duration.ofMinutes(15));
            assertThat(properties.reconciliation().initialDelay()).isEqualTo(Duration.ofSeconds(30));
            assertThat(properties.reconciliation().jitter()).isEqualTo(0.2);
            assertThat(context.getBean(ReconciliationSchedule.class).deadline()).isEqualTo(Duration.ofMinutes(15));
        });
    }

    @Test
    void theRecoveryWorkersHaveTheDefaultsOfSection66And952() {
        contextRunner.run(context -> {
            PaymentProperties properties = context.getBean(PaymentProperties.class);
            PaymentProperties.Reconciliation reconciliation = properties.reconciliation();
            assertThat(reconciliation.backoffMultiplier()).isEqualTo(2);
            assertThat(reconciliation.maxDelay()).isEqualTo(Duration.ofMinutes(5));
            assertThat(reconciliation.voidRetryInterval()).isEqualTo(Duration.ofMinutes(5));
            assertThat(reconciliation.enabled()).isTrue();
            assertThat(reconciliation.interval()).isEqualTo(Duration.ofSeconds(5));
            assertThat(reconciliation.maxPerPoll()).isEqualTo(20);
            assertThat(properties.stalePendingThreshold()).isEqualTo(Duration.ofMinutes(5));
            assertThat(properties.stalePendingRecovery().enabled()).isTrue();
            assertThat(properties.stalePendingRecovery().interval()).isEqualTo(Duration.ofSeconds(30));
            assertThat(properties.stalePendingRecovery().batchSize()).isEqualTo(100);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"gateway.timeout=0s", "gateway.timeout=-1s", "reconciliation.deadline=0s",
            "reconciliation.initial-delay=0s", "reconciliation.jitter=-0.1", "reconciliation.jitter=1",
            "reconciliation.initial-delay=8m", "reconciliation.backoff-multiplier=0.5",
            "reconciliation.max-delay=0s", "reconciliation.void-retry-interval=0s", "reconciliation.interval=0s",
            "reconciliation.max-per-poll=0", "stale-pending-threshold=0s", "stale-pending-threshold=-1m",
            "stale-pending-recovery.interval=0s", "stale-pending-recovery.batch-size=0"})
    void anUnusableValueDoesNotStart(String property) {
        contextRunner.withPropertyValues("flashforge.payment." + property)
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().rootCause().hasMessageContaining("flashforge.payment."));
    }

    @Test
    void aFirstCheckOfHalfTheDeadlineIsAllowed() {
        contextRunner.withPropertyValues("flashforge.payment.reconciliation.initial-delay=450s")
                .run(context -> assertThat(context).hasNotFailed());
    }
}
