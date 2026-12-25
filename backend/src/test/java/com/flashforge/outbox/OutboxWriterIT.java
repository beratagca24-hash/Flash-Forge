package com.flashforge.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.flashforge.outbox.application.OutboxWriter;
import com.flashforge.outbox.domain.AggregateType;
import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.shared.correlation.CorrelationId;
import com.flashforge.support.PostgresIntegrationTest;
import com.flashforge.support.Repetitions;

/**
 * OUT-001 against a real PostgreSQL: the writer only joins a business transaction (O-01, O-02), writes a
 * {@code PENDING} event with the catalog's type, version and the MDC's correlation ID, and its catalog is the one
 * the database accepts. The reservation flow (T1) is covered by {@code ReservationIT}.
 */
class OutboxWriterIT extends PostgresIntegrationTest {

    private static final Pattern QUOTED = Pattern.compile("'([^']+)'");

    @Autowired
    private OutboxWriter writer;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private DataSource dataSource;

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    /** The writer never opens a transaction: without the caller's, it fails and writes nothing. */
    @Test
    void refusesToRunOutsideATransaction() {
        UUID aggregateId = UUID.randomUUID();

        assertThatThrownBy(() -> writer.append(OutboxEventType.RESERVATION_EXPIRED, aggregateId,
                payloadOf(OutboxEventType.RESERVATION_EXPIRED)))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(countEvents()).isZero();
    }

    /**
     * O-01: the event is written in the business transaction. Before the commit another session sees neither the
     * business row nor the event; after it, both. The event is {@code PENDING}, due at once on the database clock,
     * never attempted or leased, and carries the MDC's correlation ID.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void o01TheEventIsCommittedWithTheBusinessChange() {
        MDC.put(CorrelationId.MDC_KEY, "corr-o01");
        Instant before = databaseNow();
        UUID[] written = new UUID[2];

        inTransaction(() -> {
            written[0] = testData.createProduct();
            written[1] = writer.append(OutboxEventType.RESERVATION_EXPIRED, written[0],
                    payloadOf(OutboxEventType.RESERVATION_EXPIRED));
            assertThat(countFromAnotherSession("outbox_events")).isZero();
            assertThat(countFromAnotherSession("products")).isZero();
        });
        Instant after = databaseNow();

        assertThat(countFromAnotherSession("outbox_events")).isEqualTo(1);
        assertThat(countFromAnotherSession("products")).isEqualTo(1);
        Map<String, Object> event = jdbcClient.sql("""
                        SELECT id, aggregate_type, aggregate_id, event_type, schema_version, status, attempt_count,
                               correlation_id, next_attempt_at, created_at, locked_by, locked_at, locked_until,
                               processed_at, last_error, payload::text AS payload
                          FROM outbox_events
                        """).query().singleRow();
        assertThat(event.get("id")).isEqualTo(written[1]);
        assertThat(event.get("aggregate_type")).isEqualTo("RESERVATION");
        assertThat(event.get("aggregate_id")).isEqualTo(written[0]);
        assertThat(event.get("event_type")).isEqualTo("ReservationExpired");
        assertThat(event.get("schema_version")).isEqualTo(1);
        assertThat(event.get("status")).isEqualTo("PENDING");
        assertThat(event.get("attempt_count")).isEqualTo(0);
        assertThat(event.get("correlation_id")).isEqualTo("corr-o01");
        assertThat(toInstant(event.get("next_attempt_at"))).isBetween(before, after);
        assertThat(toInstant(event.get("created_at"))).isBetween(before, after);
        assertThat(event).containsEntry("locked_by", null).containsEntry("locked_at", null)
                .containsEntry("locked_until", null).containsEntry("processed_at", null)
                .containsEntry("last_error", null);
        assertThat((String) event.get("payload")).contains("\"productId\"", "\"quantity\"", "\"reservationId\"");
    }

    /** O-02: when the business transaction rolls back, the event goes with it. */
    @RepeatedTest(Repetitions.CHAOS)
    void o02TheEventIsRolledBackWithTheBusinessChange() {
        assertThatThrownBy(() -> inTransaction(() -> {
            UUID productId = testData.createProduct();
            writer.append(OutboxEventType.RESERVATION_EXPIRED, productId, payloadOf(OutboxEventType.RESERVATION_EXPIRED));
            throw new IllegalStateException("business failure after the event");
        })).hasMessage("business failure after the event");

        assertThat(countEvents()).isZero();
        assertThat(jdbcClient.sql("SELECT count(*) FROM products").query(Long.class).single()).isZero();
    }

    /** A worker without a correlation ID in the MDC writes {@code NULL}. */
    @Test
    void theCorrelationIdIsNullWithoutOneInTheMdc() {
        inTransaction(() -> writer.append(OutboxEventType.PAYMENT_SUCCEEDED, UUID.randomUUID(),
                payloadOf(OutboxEventType.PAYMENT_SUCCEEDED)));

        assertThat(jdbcClient.sql("SELECT correlation_id IS NULL FROM outbox_events").query(Boolean.class).single())
                .isTrue();
    }

    /** Every type of the catalog is accepted by the database's CHECK constraints, with its aggregate type. */
    @ParameterizedTest
    @EnumSource(OutboxEventType.class)
    void everyCatalogTypeCanBeWritten(OutboxEventType type) {
        UUID aggregateId = UUID.randomUUID();
        inTransaction(() -> writer.append(type, aggregateId, payloadOf(type)));

        assertThat(jdbcClient.sql("""
                        SELECT aggregate_type = :aggregateType AND event_type = :eventType AND status = 'PENDING'
                          FROM outbox_events WHERE aggregate_id = :aggregateId
                        """)
                .param("aggregateType", type.aggregateType().name())
                .param("eventType", type.eventName())
                .param("aggregateId", aggregateId)
                .query(Boolean.class).single()).isTrue();
    }

    /** The code's catalog and the database's CHECK lists are the same sets (Architecture.md §6.9, V6). */
    @Test
    void theCatalogEqualsTheDatabaseConstraints() {
        assertThat(quotedValuesOf("ck_outbox_events_event_type")).isEqualTo(
                Arrays.stream(OutboxEventType.values()).map(OutboxEventType::eventName).collect(Collectors.toSet()));
        assertThat(quotedValuesOf("ck_outbox_events_aggregate_type")).isEqualTo(
                Arrays.stream(AggregateType.values()).map(Enum::name).collect(Collectors.toSet()));
    }

    private void inTransaction(Runnable work) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        template.executeWithoutResult(status -> work.run());
    }

    /** A payload with exactly the catalog's fields; the writer checks only their names and non-null values. */
    private static Map<String, Object> payloadOf(OutboxEventType type) {
        Map<String, Object> payload = new HashMap<>();
        type.payloadFields().forEach(field -> payload.put(field, field + "-value"));
        return payload;
    }

    private Set<String> quotedValuesOf(String constraint) {
        String definition = jdbcClient.sql("SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = :name")
                .param("name", constraint).query(String.class).single();
        Matcher matcher = QUOTED.matcher(definition);
        Set<String> values = new HashSet<>();
        while (matcher.find()) {
            values.add(matcher.group(1));
        }
        return values;
    }

    /** Counts on a connection of its own, outside the test thread's transaction. */
    private long countFromAnotherSession(String table) {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery("SELECT count(*) FROM " + table)) {
            result.next();
            return result.getLong(1);
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private long countEvents() {
        return jdbcClient.sql("SELECT count(*) FROM outbox_events").query(Long.class).single();
    }

    private Instant databaseNow() {
        return jdbcClient.sql("SELECT clock_timestamp()").query(OffsetDateTime.class).single().toInstant();
    }

    private static Instant toInstant(Object timestamp) {
        return switch (timestamp) {
            case OffsetDateTime offset -> offset.toInstant();
            case Timestamp sql -> sql.toInstant();
            default -> throw new AssertionError("Unexpected timestamp type " + timestamp.getClass());
        };
    }
}
