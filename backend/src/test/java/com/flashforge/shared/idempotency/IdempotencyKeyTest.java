package com.flashforge.shared.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The key format of ADR-007 §6 (I-09 without HTTP) and the request hash. */
class IdempotencyKeyTest {

    @Test
    void aMissingHeaderIsMissing() {
        assertThatThrownBy(() -> IdempotencyKey.parse(null)).isInstanceOf(IdempotencyKeyMissingException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "has space", "dot.not.allowed", "slash/no", "ümlaut", "tab\t"})
    void aKeyWithOtherCharactersIsInvalid(String header) {
        assertThatThrownBy(() -> IdempotencyKey.parse(header)).isInstanceOf(IdempotencyKeyInvalidException.class);
    }

    @Test
    void theLengthIsOneTo255() {
        assertThat(IdempotencyKey.parse("a").value()).isEqualTo("a");
        assertThat(IdempotencyKey.parse("b".repeat(255)).value()).hasSize(255);
        assertThatThrownBy(() -> IdempotencyKey.parse("c".repeat(256)))
                .isInstanceOf(IdempotencyKeyInvalidException.class);
    }

    @Test
    void aUuidAndTheWholeAlphabetAreValid() {
        assertThat(IdempotencyKey.parse(UUID.randomUUID().toString())).isNotNull();
        assertThat(IdempotencyKey.parse("AZaz09_-")).isNotNull();
    }

    @Test
    void theRequestHashIsTheSha256HexOfTheCanonicalRequest() {
        IdempotentRequest request = new IdempotentRequest(IdempotencyScope.CREATE_RESERVATION, UUID.randomUUID(),
                IdempotencyKey.parse("k"), "abc");

        assertThat(request.requestHash())
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }
}
