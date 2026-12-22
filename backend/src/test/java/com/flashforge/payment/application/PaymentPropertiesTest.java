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

    @ParameterizedTest
    @ValueSource(strings = {"gateway.timeout=0s", "gateway.timeout=-1s", "reconciliation.deadline=0s",
            "reconciliation.initial-delay=0s", "reconciliation.jitter=-0.1", "reconciliation.jitter=1",
            "reconciliation.initial-delay=8m"})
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
