package com.flashforge.outbox.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.outbox.infrastructure.OutboxEventRepository;
import com.flashforge.outbox.infrastructure.OutboxEventRepository.ClaimedRow;
import com.flashforge.shared.transaction.TransientDbRetryExecutor;
import com.flashforge.shared.worker.WorkerLeaseProperties;
import com.flashforge.support.ObservedMeters;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/**
 * Paths of {@link OutboxDispatcher} that the database tests cannot provoke reliably: a handler that fails after its
 * completion committed, a failure write that fails, and a claim that fails. Each must leave the round in a defined
 * state without stopping the worker. The SQL and the guarded writes are covered by the {@code Outbox*IT} tests.
 */
class OutboxDispatcherTest {

    private final OutboxEventRepository repository = mock(OutboxEventRepository.class);
    private final ObservedMeters observed = new ObservedMeters();
    private final SimpleMeterRegistry meterRegistry = observed.meters();
    private final OutboxRetryPolicy retryPolicy = new OutboxRetryPolicy(
            new OutboxRetryProperties(10, Duration.ofSeconds(10), Duration.ofMinutes(5), 0.2), () -> 0.5);
    private final WorkerLeaseProperties lease = new WorkerLeaseProperties(Duration.ofSeconds(30), Duration.ofSeconds(15));

    private UUID first;
    private UUID second;

    @BeforeEach
    void twoDueEvents() {
        first = UUID.randomUUID();
        second = UUID.randomUUID();
        when(repository.claimNext(anyCollection(), anyString(), eq(lease.lease())))
                .thenReturn(Optional.of(row(first)), Optional.of(row(second)), Optional.empty());
    }

    /** A handler that throws after its completing transaction committed: the event is done, nothing is written. */
    @Test
    void aFailureAfterTheCompletionCommittedWritesNothing() {
        OutboxDispatcher dispatcher = dispatcher(handler(event -> {
            event.markCompleted();
            throw new IllegalStateException("after commit");
        }));

        assertThat(dispatcher.runOnce()).isEqualTo(2);

        verify(repository, never()).scheduleRetry(any(), anyString(), any(), anyString());
        verify(repository, never()).markDeadLetter(any(), anyString(), anyString());
        assertThat(observed.count(OutboxDispatcher.DISPATCH_OBSERVATION, "event.type", "ReservationCreated",
                "outcome", "processed", "error", "none")).isEqualTo(2);
    }

    /** If the failure cannot be recorded, the event stays leased (claimed again later) and the round goes on. */
    @Test
    void aFailedFailureWriteDoesNotStopTheRound() {
        when(repository.scheduleRetry(eq(first), anyString(), any(), anyString()))
                .thenThrow(new DataAccessResourceFailureException("database down"));
        when(repository.scheduleRetry(eq(second), anyString(), any(), anyString())).thenReturn(1);
        OutboxDispatcher dispatcher = dispatcher(handler(event -> {
            throw new IllegalStateException("temporary");
        }));

        assertThat(dispatcher.runOnce()).isEqualTo(2);

        verify(repository).scheduleRetry(eq(second), eq("token-" + second), eq(Duration.ofSeconds(10)),
                eq("IllegalStateException: temporary"));
        // OPS-003: one observation per event; the handler's failure is the span's error.
        assertThat(observed.count(OutboxDispatcher.DISPATCH_OBSERVATION, "outcome", "not_recorded", "error",
                "IllegalStateException")).isEqualTo(1);
        assertThat(observed.count(OutboxDispatcher.DISPATCH_OBSERVATION, "outcome", "retry_scheduled", "error",
                "IllegalStateException")).isEqualTo(1);
    }

    /** A claim that fails ends the round quietly; the next round tries again. */
    @Test
    void aFailingClaimEndsTheRound() {
        when(repository.claimNext(anyCollection(), anyString(), eq(lease.lease())))
                .thenThrow(new DataAccessResourceFailureException("no connection"));

        assertThat(dispatcher(handler(event -> { })).runOnce()).isZero();
    }

    /** Only dispatchable types are claimed: without the OrderCreated handler, OrderCreated is not in the list. */
    @Test
    @SuppressWarnings("unchecked")
    void theClaimAsksOnlyForDispatchableTypes() {
        org.mockito.ArgumentCaptor<java.util.Collection<String>> types =
                org.mockito.ArgumentCaptor.forClass(java.util.Collection.class);
        when(repository.markProcessed(any(), anyString())).thenReturn(1);
        OutboxDispatcher dispatcher = new OutboxDispatcher(repository, new OutboxEventHandlerRegistry(List.of()),
                retryPolicy, new TransientDbRetryExecutor(meterRegistry), lease, 50, meterRegistry,
                observed.observations());

        dispatcher.runOnce();

        verify(repository, org.mockito.Mockito.atLeastOnce()).claimNext(types.capture(), anyString(), eq(lease.lease()));
        assertThat(types.getValue()).doesNotContain("OrderCreated").contains("ReservationCreated", "ReservationExpired",
                "PaymentSucceeded", "PaymentFailed", "PaymentVoided", "PaymentOutcomeUnknown", "InventoryAdjusted");
    }

    private OutboxDispatcher dispatcher(OutboxEventHandler handler) {
        return new OutboxDispatcher(repository, new OutboxEventHandlerRegistry(List.of(handler)), retryPolicy,
                new TransientDbRetryExecutor(meterRegistry), lease, 50, meterRegistry, observed.observations());
    }

    private static OutboxEventHandler handler(java.util.function.Consumer<ClaimedOutboxEvent> body) {
        return new OutboxEventHandler() {
            @Override
            public OutboxEventType eventType() {
                return OutboxEventType.RESERVATION_CREATED;
            }

            @Override
            public void handle(ClaimedOutboxEvent event) {
                body.accept(event);
            }
        };
    }

    private static ClaimedRow row(UUID id) {
        return new ClaimedRow(id, "ReservationCreated", UUID.randomUUID(), 1, "{}", null, 1, "token-" + id);
    }
}
