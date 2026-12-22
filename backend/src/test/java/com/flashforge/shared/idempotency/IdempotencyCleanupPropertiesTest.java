package com.flashforge.shared.idempotency;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/**
 * {@code flashforge.idempotency.cleanup.*}: the defaults of {@code Architecture.md} §9.5 (every 5 minutes, 1000
 * per batch), and no start with an unusable value.
 */
class IdempotencyCleanupPropertiesTest {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner().withUserConfiguration(PropertiesOnly.class);

    @Test
    void theDefaultsAreEnabledEveryFiveMinutesAndAThousandPerBatch() {
        contextRunner.run(context -> {
            IdempotencyCleanupProperties properties = context.getBean(IdempotencyCleanupProperties.class);
            assertThat(properties.enabled()).isTrue();
            assertThat(properties.interval()).isEqualTo(Duration.ofMinutes(5));
            assertThat(properties.batchSize()).isEqualTo(1000);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"interval=0s", "interval=-1m", "batch-size=0"})
    void anUnusableValueDoesNotStart(String property) {
        contextRunner.withPropertyValues("flashforge.idempotency.cleanup." + property)
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().rootCause().hasMessageContaining("flashforge.idempotency.cleanup."));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(IdempotencyCleanupProperties.class)
    static class PropertiesOnly {
    }
}
