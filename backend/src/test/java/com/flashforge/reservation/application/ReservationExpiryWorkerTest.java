package com.flashforge.reservation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.InvocationOnMock;
import org.slf4j.MDC;

import com.flashforge.reservation.application.ReservationTransitions.ExpiryOutcome;
import com.flashforge.shared.correlation.CorrelationId;
import com.flashforge.shared.transaction.TransientDbRetryExecutor;
import com.flashforge.support.ObservedMeters;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/**
 * The round logic of the expiry worker, with the per-reservation transaction replaced by a fake: when a poll
 * ends, how a failing reservation is passed over, and the correlation ID of each unit of work. The transaction
 * itself runs against PostgreSQL in {@code ReservationExpiryIT}.
 */
class ReservationExpiryWorkerTest {

    private static final UUID A = UUID.fromString("00000000-0000-4000-8000-00000000000a");
    private static final UUID B = UUID.fromString("00000000-0000-4000-8000-00000000000b");
    private static final UUID C = UUID.fromString("00000000-0000-4000-8000-00000000000c");

    private ReservationTransitions transitions;
    private final List<UUID> due = new ArrayList<>();
    private final List<UUID> failing = new ArrayList<>();
    private final List<List<UUID>> exclusions = new ArrayList<>();
    private final List<String> correlationIds = new ArrayList<>();
    private final ObservedMeters observed = new ObservedMeters();

    @BeforeEach
    void setUp() {
        transitions = mock(ReservationTransitions.class);
        when(transitions.expireNextDue(any(), any())).thenAnswer(this::fakeExpireNextDue);
    }

    @Test
    void expiresEveryDueReservationAndStopsWhenNoneIsLeft() {
        due.addAll(List.of(A, B, C));

        assertThat(worker(100).runOnce()).isEqualTo(3);

        assertThat(due).isEmpty();
        assertThat(exclusions).hasSize(4);
        // OPS-003: one observation per unit, the claim that ends the poll included, and a successful run.
        assertThat(unitCount("expired")).isEqualTo(3);
        assertThat(unitCount("none_due")).isEqualTo(1);
        assertThat(runs("success")).isEqualTo(1);
        assertThat(runs("failure")).isZero();
    }

    /** A reservation that fails is passed over for the rest of the poll; the others still expire. */
    @Test
    void aFailingReservationDoesNotBlockTheOthers() {
        due.addAll(List.of(A, B, C));
        failing.add(A);

        assertThat(worker(100).runOnce()).isEqualTo(2);

        assertThat(due).containsExactly(A);
        assertThat(exclusions).containsExactly(List.of(), List.of(A), List.of(A), List.of(A));
        assertThat(observed.count(ReservationExpiryWorker.UNIT_OBSERVATION, "outcome", "failed", "error",
                "IllegalStateException")).isEqualTo(1);
        assertThat(unitCount("expired")).isEqualTo(2);
        assertThat(runs("failure")).isEqualTo(1);
        assertThat(runs("success")).isZero();
    }

    /** A poll claims at most batch-size reservations, failures included. */
    @Test
    void aPollClaimsAtMostTheBatchSize() {
        due.addAll(List.of(A, B, C));
        failing.add(A);

        assertThat(worker(2).runOnce()).isEqualTo(1);

        assertThat(due).containsExactly(A, C);
        assertThat(exclusions).hasSize(2);
    }

    /** A failure before any reservation was claimed (e.g. no connection) ends the poll at once. */
    @Test
    void aFailureBeforeTheClaimEndsThePoll() {
        doThrow(new IllegalStateException("no connection")).when(transitions).expireNextDue(any(), any());

        assertThat(worker(100).runOnce()).isZero();
        assertThat(observed.count(ReservationExpiryWorker.UNIT_OBSERVATION, "outcome", "failed")).isEqualTo(1);
        assertThat(runs("failure")).isEqualTo(1);
    }

    /** ADR-010 §5: a new correlation ID per unit of work, in the MDC only while it runs. */
    @Test
    void eachUnitOfWorkHasANewCorrelationIdThatIsRemovedAfterwards() {
        due.addAll(List.of(A, B));
        failing.add(A);

        worker(100).runOnce();

        assertThat(correlationIds).hasSize(3).doesNotHaveDuplicates().doesNotContainNull();
        assertThat(MDC.get(CorrelationId.MDC_KEY)).isNull();
    }

    private ReservationExpiryWorker worker(int batchSize) {
        return new ReservationExpiryWorker(transitions, new TransientDbRetryExecutor(new SimpleMeterRegistry()),
                new ReservationExpiryProperties(true, Duration.ofSeconds(1), batchSize), observed.meters(),
                observed.observations());
    }

    /** Units observed with this outcome and no error. */
    private long unitCount(String outcome) {
        return observed.count(ReservationExpiryWorker.UNIT_OBSERVATION, "outcome", outcome, "error", "none");
    }

    private double runs(String result) {
        return observed.meters().get(ReservationExpiryWorker.RUNS_METRIC).tag("result", result).counter().count();
    }

    /** Claims the first due reservation that is not excluded, like the SQL scan, then expires or fails it. */
    private ExpiryOutcome fakeExpireNextDue(InvocationOnMock invocation) {
        Collection<UUID> excluded = invocation.getArgument(0);
        Consumer<UUID> onClaimed = invocation.getArgument(1);
        exclusions.add(List.copyOf(excluded));
        correlationIds.add(MDC.get(CorrelationId.MDC_KEY));
        UUID next = due.stream().filter(id -> !excluded.contains(id)).findFirst().orElse(null);
        if (next == null) {
            return ExpiryOutcome.NONE_DUE;
        }
        onClaimed.accept(next);
        if (failing.contains(next)) {
            throw new IllegalStateException("forced failure of " + next);
        }
        due.remove(next);
        return ExpiryOutcome.EXPIRED;
    }
}
