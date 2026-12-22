package com.flashforge.outbox.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;

import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.outbox.infrastructure.OutboxEventRepository;
import com.flashforge.shared.correlation.CorrelationId;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The catalog check of {@link OutboxWriter}: a payload must have exactly the fields of its event type, so nothing
 * else (such as a customer's email) can reach an event. The transaction rule ({@code MANDATORY}) is a proxy
 * feature and is covered by {@code OutboxWriterIT}.
 */
class OutboxWriterTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final UUID RESERVATION_ID = UUID.fromString("0f0e0d0c-0000-4000-8000-000000000001");

    private OutboxEventRepository repository;
    private OutboxWriter writer;

    @BeforeEach
    void setUp() {
        repository = mock(OutboxEventRepository.class);
        writer = new OutboxWriter(repository, JSON);
    }

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void writesTheCatalogFieldsWithTypeVersionAndCorrelationId() {
        MDC.put(CorrelationId.MDC_KEY, "corr-unit");
        UUID id = writer.append(OutboxEventType.RESERVATION_CREATED, RESERVATION_ID, reservationCreated());

        ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
        verify(repository).insertPending(eq(id), eq("RESERVATION"), eq(RESERVATION_ID), eq("ReservationCreated"),
                eq(1), payload.capture(), eq("corr-unit"));
        JsonNode json = JSON.readTree(payload.getValue());
        assertThat(json.get("reservationId").asString()).isEqualTo(RESERVATION_ID.toString());
        assertThat(json.get("quantity").asInt()).isEqualTo(2);
        assertThat(json.get("expiresAt").asString()).isEqualTo("2026-12-22T10:15:30.123456Z");
    }

    @Test
    void theCorrelationIdIsNullWithoutOneInTheMdc() {
        writer.append(OutboxEventType.RESERVATION_CREATED, RESERVATION_ID, reservationCreated());

        verify(repository).insertPending(any(), anyString(), eq(RESERVATION_ID), anyString(), anyInt(), anyString(),
                isNull());
    }

    @Test
    void refusesAFieldOutsideTheCatalog() {
        Map<String, Object> payload = reservationCreated();
        payload.put("customerEmail", "customer@example.test");

        assertRefused(payload, "differ from the catalog");
    }

    @Test
    void refusesAMissingField() {
        Map<String, Object> payload = reservationCreated();
        payload.remove("expiresAt");

        assertRefused(payload, "differ from the catalog");
    }

    @Test
    void refusesANullField() {
        Map<String, Object> payload = reservationCreated();
        payload.put("campaignId", null);

        assertRefused(payload, "campaignId is null");
    }

    @Test
    void refusesAPayloadThatIsNotAJsonObject() {
        assertRefused(List.of(RESERVATION_ID), "must be a JSON object");
        assertRefused("text", "must be a JSON object");
    }

    @Test
    void theRefusalNamesNoPayloadValue() {
        Map<String, Object> payload = reservationCreated();
        payload.put("customerEmail", "secret-customer@example.test");

        assertThatThrownBy(() -> writer.append(OutboxEventType.RESERVATION_CREATED, RESERVATION_ID, payload))
                .message().doesNotContain("secret-customer@example.test");
    }

    @Test
    void refusesMissingArguments() {
        assertThatThrownBy(() -> writer.append(null, RESERVATION_ID, reservationCreated()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> writer.append(OutboxEventType.RESERVATION_CREATED, null, reservationCreated()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> writer.append(OutboxEventType.RESERVATION_CREATED, RESERVATION_ID, null))
                .isInstanceOf(NullPointerException.class);
        verifyNoInteractions(repository);
    }

    private void assertRefused(Object payload, String message) {
        assertThatThrownBy(() -> writer.append(OutboxEventType.RESERVATION_CREATED, RESERVATION_ID, payload))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(message);
        verifyNoInteractions(repository);
    }

    private static Map<String, Object> reservationCreated() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("reservationId", RESERVATION_ID);
        payload.put("campaignId", UUID.fromString("0f0e0d0c-0000-4000-8000-000000000002"));
        payload.put("productId", UUID.fromString("0f0e0d0c-0000-4000-8000-000000000003"));
        payload.put("quantity", 2);
        payload.put("expiresAt", Instant.parse("2026-12-22T10:15:30.123456Z"));
        return payload;
    }
}
