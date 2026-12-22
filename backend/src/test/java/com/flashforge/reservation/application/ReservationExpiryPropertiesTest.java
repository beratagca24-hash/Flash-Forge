package com.flashforge.reservation.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * {@code flashforge.reservation.expiry.*} bound by the configuration class the application uses: the defaults of
 * {@code Architecture.md} §6.4 / §9.5, and no start with an unusable value.
 */
class ReservationExpiryPropertiesTest {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner().withUserConfiguration(ReservationConfiguration.class);

    @Test
    void theDefaultsAreEnabledEverySecondAndAHundredPerPoll() {
        contextRunner.run(context -> {
            ReservationExpiryProperties properties = context.getBean(ReservationExpiryProperties.class);
            assertThat(properties.enabled()).isTrue();
            assertThat(properties.interval()).isEqualTo(Duration.ofSeconds(1));
            assertThat(properties.batchSize()).isEqualTo(100);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"interval=0s", "interval=-1s", "batch-size=0", "batch-size=-5"})
    void anUnusableValueDoesNotStart(String property) {
        contextRunner.withPropertyValues("flashforge.reservation.expiry." + property)
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().rootCause().hasMessageContaining("flashforge.reservation.expiry."));
    }

    @Test
    void theWorkerCanBeTurnedOff() {
        contextRunner.withPropertyValues("flashforge.reservation.expiry.enabled=false")
                .run(context -> assertThat(context.getBean(ReservationExpiryProperties.class).enabled()).isFalse());
    }
}
