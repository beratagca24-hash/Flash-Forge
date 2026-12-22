package com.flashforge.payment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * The reconciliation delays (§6.0 T6, §6.6, ADR-006 §7): the first check {@code jitter(30 s)}, 24–36 s with the
 * defaults; R1 before the deadline {@code min(30 s × 2^k, 5 min) ± 20 %} (R-04); after it {@code jitter(5 min)}.
 */
class ReconciliationScheduleTest {

    private static final PaymentProperties.Reconciliation DEFAULTS =
            PaymentProperties.Reconciliation.of(Duration.ofMinutes(15), Duration.ofSeconds(30), 0.2);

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
                PaymentProperties.Reconciliation.of(Duration.ofMinutes(15), Duration.ofSeconds(30), 0), () -> random);

        assertThat(schedule.firstCheckDelay()).isEqualTo(Duration.ofSeconds(30));
    }

    /** R-04: the nominal steps 60, 120, 240 s, then capped at 5 min; the jitter ends are 0.8 and 1.2 of a step. */
    @ParameterizedTest
    @CsvSource({"1, 60000", "2, 120000", "3, 240000", "4, 300000", "5, 300000", "30, 300000"})
    void theRetryDelayDoublesUpToTheMaximum(int k, long nominalMillis) {
        assertThat(new ReconciliationSchedule(DEFAULTS, () -> 0.5).retryDelay(k))
                .isEqualTo(Duration.ofMillis(nominalMillis));
        assertThat(new ReconciliationSchedule(DEFAULTS, () -> 0.0).retryDelay(k))
                .isEqualTo(Duration.ofMillis(Math.round(nominalMillis * 0.8)));
        assertThat(new ReconciliationSchedule(DEFAULTS, () -> 0.999999).retryDelay(k).toMillis())
                .isBetween(Math.round(nominalMillis * 1.2) - 1, Math.round(nominalMillis * 1.2));
    }

    @Test
    void theRetryDelayIsOnlyDefinedForACountedCheck() {
        ReconciliationSchedule schedule = new ReconciliationSchedule(DEFAULTS, () -> 0.5);

        assertThatThrownBy(() -> schedule.retryDelay(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> schedule.retryDelay(-1)).isInstanceOf(IllegalArgumentException.class);
    }

    /** R-08's spacing: a void is retried every 4–6 minutes, without limit. */
    @ParameterizedTest
    @CsvSource({"0.0, 240000", "0.5, 300000", "0.999999, 360000"})
    void aVoidIsRetriedEveryFiveMinutesWithJitter(double random, long expectedMillis) {
        ReconciliationSchedule schedule = new ReconciliationSchedule(DEFAULTS, () -> random);

        assertThat(schedule.voidRetryDelay()).isEqualTo(Duration.ofMillis(expectedMillis));
    }

    @Test
    void anotherMultiplierAndMaximumAreUsed() {
        PaymentProperties.Reconciliation linear = new PaymentProperties.Reconciliation(Duration.ofMinutes(15),
                Duration.ofSeconds(30), 0, 1, Duration.ofMinutes(1), Duration.ofMinutes(2), true,
                Duration.ofSeconds(5), 20);
        ReconciliationSchedule schedule = new ReconciliationSchedule(linear, () -> 0.3);

        assertThat(schedule.retryDelay(1)).isEqualTo(Duration.ofSeconds(30));
        assertThat(schedule.retryDelay(7)).isEqualTo(Duration.ofSeconds(30));
        assertThat(schedule.voidRetryDelay()).isEqualTo(Duration.ofMinutes(2));
    }
}
