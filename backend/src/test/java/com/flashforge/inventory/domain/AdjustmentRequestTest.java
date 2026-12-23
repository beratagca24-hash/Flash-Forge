package com.flashforge.inventory.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.flashforge.shared.error.InvalidRequestException;

/** The body rules of the Admin stock adjustment (INV-003, {@code ApiSpecification.md} §5.5) without HTTP. */
class AdjustmentRequestTest {

    private static final UUID PRODUCT = UUID.randomUUID();

    @ParameterizedTest
    @ValueSource(ints = {1, -1, Integer.MAX_VALUE, Integer.MIN_VALUE})
    void acceptsAnyDeltaButZero(int delta) {
        assertThat(AdjustmentRequest.of(PRODUCT, delta, "Stock count"))
                .isEqualTo(new AdjustmentRequest(PRODUCT, delta, "Stock count"));
    }

    @Test
    void rejectsAZeroOrMissingDelta() {
        assertInvalid(0, "Stock count", "delta must not be 0");
        assertInvalid(null, "Stock count", "delta is required");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "\t\n"})
    void rejectsABlankReason(String reason) {
        assertInvalid(5, reason, "reason is required");
    }

    @Test
    void rejectsAMissingReason() {
        assertInvalid(5, null, "reason is required");
    }

    @Test
    void theReasonIsStrippedAndLimitedTo500Characters() {
        assertThat(AdjustmentRequest.of(PRODUCT, 5, "  Damaged in storage \n").reason()).isEqualTo("Damaged in storage");
        assertThat(AdjustmentRequest.of(PRODUCT, 5, " " + "r".repeat(500) + " ").reason()).hasSize(500);
        assertInvalid(5, "r".repeat(501), "reason must be at most 500 characters");
    }

    @Test
    void theProductIsRequired() {
        assertThatThrownBy(() -> AdjustmentRequest.of(null, 5, "Stock count"))
                .isInstanceOf(InvalidRequestException.class);
    }

    private static void assertInvalid(Integer delta, String reason, String message) {
        assertThatThrownBy(() -> AdjustmentRequest.of(PRODUCT, delta, reason))
                .isInstanceOf(InvalidRequestException.class).hasMessage(message);
    }
}
