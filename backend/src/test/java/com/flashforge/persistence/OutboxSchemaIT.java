package com.flashforge.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;

import com.flashforge.support.PostgresIntegrationTest;

/** DB-009: O-10 and the lease rules of the outbox table. */
class OutboxSchemaIT extends PostgresIntegrationTest {

    @ParameterizedTest
    @ValueSource(strings = {"ReservationCreated", "ReservationExpired", "OrderCreated", "PaymentSucceeded",
            "PaymentFailed", "PaymentVoided", "PaymentOutcomeUnknown", "InventoryAdjusted"})
    void acceptsEveryEventTypeOfTheCatalog(String eventType) {
        assertThatCode(() -> insert("RESERVATION", eventType, "PENDING", "", "")).doesNotThrowAnyException();
    }

    @Test
    void o10RejectsAnEventTypeOutsideTheCatalog() {
        assertViolates("ck_outbox_events_event_type",
                () -> insert("ORDER", "OrderShipped", "PENDING", "", ""));
    }

    @Test
    void o10RejectsAnAggregateTypeOutsideTheCatalog() {
        assertViolates("ck_outbox_events_aggregate_type",
                () -> insert("CAMPAIGN", "OrderCreated", "PENDING", "", ""));
    }

    @Test
    void rejectsAnUnknownStatus() {
        assertViolates("ck_outbox_events_status", () -> insert("ORDER", "OrderCreated", "DONE", "", ""));
    }

    @Test
    void aProcessingEventMustBeLeased() {
        assertViolates("ck_outbox_events_processing_is_leased",
                () -> insert("ORDER", "OrderCreated", "PROCESSING", "", ""));
    }

    @Test
    void aLeaseIsEitherCompleteOrAbsent() {
        assertViolates("ck_outbox_events_lease_complete",
                () -> insert("ORDER", "OrderCreated", "PENDING", ", locked_by", ", 'worker-1'"));
        assertThatCode(() -> insert("ORDER", "OrderCreated", "PROCESSING",
                ", locked_by, locked_at, locked_until",
                ", 'worker-1', clock_timestamp(), clock_timestamp() + INTERVAL '30 seconds'"))
                .doesNotThrowAnyException();
    }

    @Test
    void aProcessedEventHasAProcessingTime() {
        assertViolates("ck_outbox_events_processed_at",
                () -> insert("ORDER", "OrderCreated", "PROCESSED", "", ""));
    }

    @Test
    void hasTheIndexesForClaimingLeaseRecoveryAndHistory() {
        List<String> indexes = jdbcClient.sql("""
                        SELECT indexname FROM pg_indexes
                         WHERE schemaname = 'flashforge' AND tablename = 'outbox_events'
                        """).query(String.class).list();

        assertThat(indexes).contains("ix_outbox_events_due", "ix_outbox_events_leased", "ix_outbox_events_claimable",
                "ix_outbox_events_aggregate");
    }

    /** {@code aggregate_id} points to no particular table, so any ID is accepted. */
    private void insert(String aggregateType, String eventType, String status, String extraColumns,
            String extraValues) {
        jdbcClient.sql("""
                        INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, schema_version,
                                                   payload, status%s)
                        VALUES (:id, :aggregateType, :aggregateId, :eventType, 1, CAST('{}' AS jsonb), :status%s)
                        """.formatted(extraColumns, extraValues))
                .param("id", UUID.randomUUID())
                .param("aggregateType", aggregateType)
                .param("aggregateId", UUID.randomUUID())
                .param("eventType", eventType)
                .param("status", status)
                .update();
    }

    private static void assertViolates(String constraint, Runnable statement) {
        assertThatThrownBy(statement::run)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }
}
