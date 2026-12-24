package com.flashforge.outbox;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterEach;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.flashforge.outbox.application.ClaimedOutboxEvent;
import com.flashforge.outbox.application.OutboxDispatcher;
import com.flashforge.outbox.application.OutboxEventCompletion;
import com.flashforge.outbox.application.OutboxEventHandler;
import com.flashforge.outbox.application.OutboxEventHandlerRegistry;
import com.flashforge.outbox.application.OutboxRetryPolicy;
import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.outbox.infrastructure.OutboxEventRepository;
import com.flashforge.outbox.infrastructure.OutboxEventRepository.ClaimedRow;
import com.flashforge.shared.transaction.TransientDbRetryExecutor;
import com.flashforge.shared.worker.LeaseTokens;
import com.flashforge.shared.worker.WorkerLeaseProperties;
import com.flashforge.support.PostgresIntegrationTest;
import com.flashforge.support.WorkerThread;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.ObservationRegistry;

/**
 * Shared fixtures of the dispatcher tests (OUT-002 – OUT-004). Rounds run on a worker scheduler thread, as the
 * schedule would run them (the schedule is off in the test profile). Besides the application's dispatcher,
 * tests build dispatchers with their own handlers from the application's beans: the handlers of this class mark
 * their business effect as an {@code audit_logs} row ({@code action = 'TEST_OUTBOX_EFFECT'}, {@code entity_id} =
 * event ID), written in the same transaction as the completion, so a test can count effects per event. Times are
 * set relative to the database clock (ADR-009).
 */
abstract class OutboxDispatcherTestSupport extends PostgresIntegrationTest {

    static final String EFFECT = "TEST_OUTBOX_EFFECT";

    @Autowired
    @Qualifier("workerTaskScheduler")
    ThreadPoolTaskScheduler workerTaskScheduler;

    @Autowired
    OutboxDispatcher applicationDispatcher;

    @Autowired
    OutboxEventRepository repository;

    @Autowired
    OutboxEventCompletion completion;

    @Autowired
    OutboxRetryPolicy retryPolicy;

    @Autowired
    TransientDbRetryExecutor retryExecutor;

    @Autowired
    WorkerLeaseProperties leaseProperties;

    @Autowired
    MeterRegistry meterRegistry;

    @Autowired
    ObservationRegistry observationRegistry;

    @Autowired
    PlatformTransactionManager transactionManager;

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    /** A dispatcher with exactly these handlers (types without one are marked PROCESSED if the catalog allows). */
    OutboxDispatcher dispatcher(int maxPerPoll, OutboxEventHandler... handlers) {
        return new OutboxDispatcher(repository, new OutboxEventHandlerRegistry(List.of(handlers)), retryPolicy,
                retryExecutor, leaseProperties, maxPerPoll, meterRegistry, observationRegistry);
    }

    OutboxDispatcher dispatcher(OutboxEventHandler... handlers) {
        return dispatcher(50, handlers);
    }

    static OutboxEventHandler handler(OutboxEventType type, Consumer<ClaimedOutboxEvent> body) {
        return new OutboxEventHandler() {
            @Override
            public OutboxEventType eventType() {
                return type;
            }

            @Override
            public void handle(ClaimedOutboxEvent event) {
                body.accept(event);
            }
        };
    }

    /** The handler's happy path: business effect + {@code PROCESSED} in one READ COMMITTED transaction. */
    void completeWithEffect(ClaimedOutboxEvent event) {
        inTransaction(() -> {
            writeEffect(event.id());
            completion.markProcessed(event);
        });
    }

    void writeEffect(UUID eventId) {
        jdbcClient.sql("""
                        INSERT INTO audit_logs (id, action, entity_type, entity_id, correlation_id)
                        VALUES (gen_random_uuid(), :action, 'OUTBOX_EVENT', :eventId, :correlationId)
                        """)
                .param("action", EFFECT).param("eventId", eventId)
                .param("correlationId", MDC.get("correlationId")).update();
    }

    long effects(UUID eventId) {
        return jdbcClient.sql("SELECT count(*) FROM audit_logs WHERE action = :action AND entity_id = :eventId")
                .param("action", EFFECT).param("eventId", eventId).query(Long.class).single();
    }

    long allEffects() {
        return jdbcClient.sql("SELECT count(*) FROM audit_logs WHERE action = :action").param("action", EFFECT)
                .query(Long.class).single();
    }

    void inTransaction(Runnable work) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        template.executeWithoutResult(status -> work.run());
    }

    int runRound(OutboxDispatcher dispatcher) {
        return WorkerThread.call(workerTaskScheduler, dispatcher::runOnce);
    }

    /** A {@code PENDING} event due {@code ageSeconds} ago, with an empty payload (the DB does not check it). */
    UUID insertEvent(OutboxEventType type, int ageSeconds) {
        return insertEvent(type, ageSeconds, null);
    }

    UUID insertEvent(OutboxEventType type, int ageSeconds, String correlationId) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, schema_version, payload,
                                                   correlation_id, status, next_attempt_at)
                        VALUES (:id, :aggregateType, :aggregateId, :eventType, 1, '{}'::jsonb, :correlationId, 'PENDING',
                                clock_timestamp() - :age * interval '1 second')
                        """)
                .param("id", id).param("aggregateType", type.aggregateType().name())
                .param("aggregateId", UUID.randomUUID()).param("eventType", type.eventName())
                .param("correlationId", correlationId).param("age", ageSeconds).update();
        return id;
    }

    /** Claims the next due event as a separate worker would (a new token), and does nothing else with it. */
    ClaimedRow claimAsAnotherWorker() {
        return WorkerThread.call(workerTaskScheduler, () -> repository.claimNext(
                List.of(OutboxEventType.values()).stream().map(OutboxEventType::eventName).toList(),
                LeaseTokens.next(), leaseProperties.lease()).orElseThrow());
    }

    /** Moves the lease of a {@code PROCESSING} event into the past, relative to the database clock. */
    void expireLease(UUID eventId) {
        jdbcClient.sql("""
                        UPDATE outbox_events SET locked_at = clock_timestamp() - interval '31 seconds',
                               locked_until = clock_timestamp() - interval '1 second'
                         WHERE id = :id AND status = 'PROCESSING'
                        """).param("id", eventId).update();
    }

    static ClaimedOutboxEvent asEvent(ClaimedRow row) {
        return new ClaimedOutboxEvent(row.id(), OutboxEventType.ofEventName(row.eventType()), row.aggregateId(),
                row.schemaVersion(), row.payload(), row.correlationId(), row.attemptCount(), row.token());
    }

    OffsetDateTime databaseNow() {
        return jdbcClient.sql("SELECT clock_timestamp()").query(OffsetDateTime.class).single();
    }

    /** A timestamp column of the event; {@code column} is a literal of the calling test. */
    OffsetDateTime timestampOf(UUID eventId, String column) {
        return jdbcClient.sql("SELECT " + column + " FROM outbox_events WHERE id = :id").param("id", eventId)
                .query(OffsetDateTime.class).single();
    }

    /** The event's columns; timestamps only for null checks (use {@link #timestampOf} to compare them). */
    Map<String, Object> event(UUID eventId) {
        return jdbcClient.sql("""
                        SELECT status, attempt_count, locked_by, locked_at, locked_until, processed_at, last_error,
                               EXTRACT(EPOCH FROM next_attempt_at - updated_at) AS retry_delay_seconds,
                               EXTRACT(EPOCH FROM locked_until - locked_at) AS lease_seconds
                          FROM outbox_events WHERE id = :id
                        """).param("id", eventId).query().singleRow();
    }

    String status(UUID eventId) {
        return jdbcClient.sql("SELECT status FROM outbox_events WHERE id = :id").param("id", eventId)
                .query(String.class).single();
    }

    long countByStatus(String status) {
        return jdbcClient.sql("SELECT count(*) FROM outbox_events WHERE status = :status").param("status", status)
                .query(Long.class).single();
    }

    double leaseLostCount() {
        Counter counter = meterRegistry.find("flashforge.worker.lease.lost").tag("worker", "outbox").counter();
        return counter == null ? 0 : counter.count();
    }

    double deadLetterCount() {
        Counter counter = meterRegistry.find("flashforge.outbox.dead.letter").counter();
        return counter == null ? 0 : counter.count();
    }
}
