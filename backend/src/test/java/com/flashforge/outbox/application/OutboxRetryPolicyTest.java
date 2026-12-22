package com.flashforge.outbox.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

/**
 * OUT-004 backoff as a pure function with injected randomness (ProjectRules §7, TestingStrategy §3.4.1):
 * {@code jitter(min(10 s × 2^(n−1), 5 min))}, jitter ±20 %, and the attempt limit of 10.
 */
class OutboxRetryPolicyTest {

    private static final OutboxRetryProperties DEFAULTS =
            new OutboxRetryProperties(10, Duration.ofSeconds(10), Duration.ofMinutes(5), 0.2);

    /** Random 0.5 gives the factor 1.0: the nominal steps 10, 20, 40, 80, 160 s, then the 300 s cap. */
    @ParameterizedTest
    @CsvSource({"1, 10", "2, 20", "3, 40", "4, 80", "5, 160", "6, 300", "7, 300", "10, 300", "1000, 300"})
    void theNominalDelayDoublesUpToTheCap(int attempt, long seconds) {
        assertThat(new OutboxRetryPolicy(DEFAULTS, () -> 0.5).delayAfter(attempt)).isEqualTo(Duration.ofSeconds(seconds));
    }

    /** The jitter's extremes: random 0 → × 0.8; random just below 1 → × 1.2 (to the millisecond). */
    @ParameterizedTest
    @CsvSource({"1, 8000, 12000", "3, 32000, 48000", "6, 240000, 360000"})
    void theJitterStaysWithinTwentyPercent(int attempt, long lowMillis, long highMillis) {
        assertThat(new OutboxRetryPolicy(DEFAULTS, () -> 0.0).delayAfter(attempt)).isEqualTo(Duration.ofMillis(lowMillis));
        assertThat(new OutboxRetryPolicy(DEFAULTS, () -> Math.nextDown(1.0)).delayAfter(attempt))
                .isEqualTo(Duration.ofMillis(highMillis));
    }

    @Test
    void withoutJitterTheDelayIsExact() {
        OutboxRetryPolicy policy = new OutboxRetryPolicy(
                new OutboxRetryProperties(3, Duration.ofSeconds(1), Duration.ofSeconds(3), 0), () -> 0.9);
        assertThat(policy.delayAfter(1)).isEqualTo(Duration.ofSeconds(1));
        assertThat(policy.delayAfter(2)).isEqualTo(Duration.ofSeconds(2));
        assertThat(policy.delayAfter(3)).isEqualTo(Duration.ofSeconds(3));
    }

    /** Attempt 10 is the last one; a claim that makes attempt 11 has exceeded the limit. */
    @Test
    void theAttemptLimitIsTen() {
        OutboxRetryPolicy policy = new OutboxRetryPolicy(DEFAULTS, () -> 0.5);
        assertThat(policy.isLastAttempt(9)).isFalse();
        assertThat(policy.isLastAttempt(10)).isTrue();
        assertThat(policy.attemptsExceeded(10)).isFalse();
        assertThat(policy.attemptsExceeded(11)).isTrue();
        assertThat(policy.maxAttempts()).isEqualTo(10);
    }

    @Test
    void anAttemptBelowOneIsRejected() {
        assertThatThrownBy(() -> new OutboxRetryPolicy(DEFAULTS, () -> 0.5).delayAfter(0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
