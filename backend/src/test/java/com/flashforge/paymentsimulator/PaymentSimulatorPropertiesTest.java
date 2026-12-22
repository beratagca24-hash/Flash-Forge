package com.flashforge.paymentsimulator;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import com.flashforge.paymentsimulator.PaymentSimulator.Scenario;

/** {@code flashforge.payment.simulator.*}: the defaults, and no start with an unusable value (PAY-001). */
class PaymentSimulatorPropertiesTest {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner().withUserConfiguration(PropertiesOnly.class);

    @Test
    void theDefaultsSucceedWithoutLatency() {
        contextRunner.run(context -> {
            PaymentSimulatorProperties properties = context.getBean(PaymentSimulatorProperties.class);
            assertThat(properties.defaultScenario()).isEqualTo(Scenario.SUCCEED);
            assertThat(properties.defaultFailureCode()).isEqualTo("CARD_DECLINED");
            assertThat(properties.latency()).isEqualTo(Duration.ZERO);
            assertThat(properties.clientThreads()).isEqualTo(4);
            assertThat(properties.clientQueueCapacity()).isEqualTo(64);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"default-failure-code=X2345678901234567890123456789012345678901234567890123456789012345",
            "latency=-1ms", "client-threads=0", "client-threads=33",
            "client-queue-capacity=0"})
    void anUnusableValueDoesNotStart(String property) {
        contextRunner.withPropertyValues("flashforge.payment.simulator." + property)
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().rootCause().hasMessageContaining("flashforge.payment.simulator."));
    }

    @Test
    void anUnknownScenarioDoesNotStart() {
        contextRunner.withPropertyValues("flashforge.payment.simulator.default-scenario=MAYBE")
                .run(context -> assertThat(context).hasFailed());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(PaymentSimulatorProperties.class)
    static class PropertiesOnly {
    }
}
