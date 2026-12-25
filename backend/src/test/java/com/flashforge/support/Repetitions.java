package com.flashforge.support;

import java.util.Arrays;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.params.provider.Arguments;

/**
 * Repetition counts of the chaos and fault scenarios (TEST-009): every scenario of {@code TestingStrategy.md} §8 runs
 * at least {@link #CHAOS} times in every build, so a flaky one fails the build instead of passing by luck. Plain
 * scenarios use {@code @RepeatedTest(Repetitions.CHAOS)}; parameterized ones take their rows from
 * {@link #times(int, Arguments...)}, since JUnit cannot repeat a parameterized test.
 */
public final class Repetitions {

    /** {@code TestingStrategy.md} §8 and §10: at least 20 runs without a flaky failure. */
    public static final int CHAOS = 20;

    private Repetitions() {
    }

    /** Every row {@code count} times, row by row in order, then again. */
    public static Stream<Arguments> times(int count, Arguments... rows) {
        return IntStream.range(0, count).boxed().flatMap(repetition -> Arrays.stream(rows));
    }
}
