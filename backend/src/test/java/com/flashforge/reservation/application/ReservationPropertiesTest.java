package com.flashforge.reservation.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * C-06: the application does not start with a reservation TTL outside 1–30 minutes. The properties are bound
 * by the same configuration class the application uses; a binding failure fails the context.
 */
class ReservationPropertiesTest {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner().withUserConfiguration(ReservationConfiguration.class);

    @ParameterizedTest
    @ValueSource(strings = {"0m", "59s", "31m", "-10m"})
    void c06AContextWithATtlOutOfRangeDoesNotStart(String ttl) {
        contextRunner.withPropertyValues("flashforge.reservation.ttl=" + ttl)
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().rootCause().hasMessageContaining("flashforge.reservation.ttl"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1m", "10m", "30m"})
    void aTtlWithinRangeIsAccepted(String ttl) {
        contextRunner.withPropertyValues("flashforge.reservation.ttl=" + ttl)
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void theDefaultsAreTenMinutesAndFiveUnits() {
        contextRunner.run(context -> {
            ReservationProperties properties = context.getBean(ReservationProperties.class);
            assertThat(properties.ttl()).isEqualTo(Duration.ofMinutes(10));
            assertThat(properties.maxQuantity()).isEqualTo(5);
        });
    }

    @Test
    void aMaxQuantityBelowOneDoesNotStart() {
        contextRunner.withPropertyValues("flashforge.reservation.max-quantity=0")
                .run(context -> assertThat(context).hasFailed());
    }
}
