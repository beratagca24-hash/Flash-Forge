package com.flashforge.shared.correlation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class CorrelationIdTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "3bfc3b8d-6eae-4d36-9d63-8ab8c4db91a1",
            "a",
            "order_42.retry-1",
            "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789._"})
    void keepsAWellFormedValue(String candidate) {
        assertThat(CorrelationId.resolve(candidate)).isEqualTo(candidate);
    }

    /** Missing, blank, too long (65), or containing characters outside the allowed set. */
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            "   ",
            "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789._-",
            "has space",
            "line\r\nforged log entry",
            "trailing-newline\n",
            "first,second",
            "<script>",
            "kimlik-ş"})
    void replacesAnythingElseWithANewUuid(String candidate) {
        String resolved = CorrelationId.resolve(candidate);

        assertThat(resolved).isNotEqualTo(candidate);
        assertThat(UUID.fromString(resolved)).hasToString(resolved);
    }

    @Test
    void generatesADifferentValueEachTime() {
        assertThat(CorrelationId.resolve(null)).isNotEqualTo(CorrelationId.resolve(null));
    }
}
