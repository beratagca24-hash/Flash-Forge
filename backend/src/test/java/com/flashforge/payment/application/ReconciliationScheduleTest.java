package com.flashforge.payment.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The first reconciliation check of T6: {@code jitter(30 s)}, 24–36 s with the defaults (§6.0 T6, ADR-006 §7). */
class ReconciliationScheduleTest {

    private static final PaymentProperties.Reconciliation DEFAULTS =
            new PaymentProperties.Reconciliation(Duration.ofMinutes(15), Duration.ofSeconds(30), 0.2);

    @ParameterizedTest
    @CsvSource({"0.0, 24000", "0.5, 30000", "0.25, 27000", "0.999999, 36000"})
    void theFirstCheckIsTheInitialDelayWithItsJitter(double random, long expectedMillis) {
        ReconciliationSchedule schedule = new ReconciliationSchedule(DEFAULTS, () -> random);

        assertThat(schedule.firstCheckDelay()).isEqualTo(Duration.ofMillis(expectedMillis));
        assertThat(schedule.deadline()).isEqualTo(Duration.ofMinutes(15));
    }

    @ParameterizedTest
    @CsvSource({"0.0", "0.7", "0.999999"})
    void withoutJitterTheFirstCheckIsExactlyTheInitialDelay(double random) {
        ReconciliationSchedule schedule = new ReconciliationSchedule(
                new PaymentProperties.Reconciliation(Duration.ofMinutes(15), Duration.ofSeconds(30), 0), () -> random);

        assertThat(schedule.firstCheckDelay()).isEqualTo(Duration.ofSeconds(30));
    }
}
