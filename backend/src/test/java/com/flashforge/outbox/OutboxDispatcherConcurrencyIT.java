package com.flashforge.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.RepeatedTest;

import com.flashforge.outbox.application.OutboxDispatcher;
import com.flashforge.outbox.application.OutboxEventHandler;
import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.support.WorkerThread;

/**
 * O-03 with real concurrency: three dispatchers (as on three worker threads or instances) start their rounds at
 * the same moment on the same events. The sets they claim are disjoint, no event is handled by two of them at
 * once or twice in a row, every event is {@code PROCESSED} after one attempt, and every handled event has exactly
 * one business effect. Repeated, because a race shows only sometimes.
 */
class OutboxDispatcherConcurrencyIT extends OutboxDispatcherTestSupport {

    private static final int DISPATCHERS = 3;

    /** 200 events with a handler and an effect, 100 without a handler. */
    @RepeatedTest(5)
    void o03ConcurrentDispatchersClaimDisjointSetsAndProduceEachEffectOnce() throws Exception {
        List<UUID> handled = new ArrayList<>();
        List<UUID> unhandled = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            if (i % 3 == 2) {
                unhandled.add(insertEvent(OutboxEventType.RESERVATION_EXPIRED, 300 - i));
            } else {
                handled.add(insertEvent(OutboxEventType.RESERVATION_CREATED, 300 - i));
            }
        }
        Map<UUID, AtomicInteger> calls = new ConcurrentHashMap<>();
        Set<UUID> inFlight = ConcurrentHashMap.newKeySet();
        AtomicInteger overlaps = new AtomicInteger();
        OutboxEventHandler handler = handler(OutboxEventType.RESERVATION_CREATED, event -> {
            if (!inFlight.add(event.id())) {
                overlaps.incrementAndGet();
            }
            try {
                calls.computeIfAbsent(event.id(), id -> new AtomicInteger()).incrementAndGet();
                completeWithEffect(event);
            } finally {
                inFlight.remove(event.id());
            }
        });
        double leaseLostBefore = leaseLostCount();

        List<Integer> claims = runConcurrently(handler, 1_000);

        assertThat(claims.stream().mapToInt(Integer::intValue).sum()).isEqualTo(300);
        assertThat(claims.stream().filter(count -> count > 0).count()).as("dispatchers that claimed events: " + claims)
                .isGreaterThanOrEqualTo(2);
        assertThat(overlaps).hasValue(0);
        assertThat(calls).hasSize(handled.size());
        assertThat(calls.values()).allMatch(count -> count.get() == 1);
        assertThat(countByStatus("PROCESSED")).isEqualTo(300);
        assertThat(jdbcClient.sql("SELECT count(*) FROM outbox_events WHERE attempt_count <> 1 OR locked_by IS NOT NULL")
                .query(Long.class).single()).isZero();
        assertThat(allEffects()).isEqualTo(handled.size());
        assertThat(jdbcClient.sql("SELECT count(DISTINCT entity_id) FROM audit_logs WHERE action = :action")
                .param("action", EFFECT).query(Long.class).single()).isEqualTo(handled.size());
        for (UUID id : unhandled) {
            assertThat(effects(id)).isZero();
        }
        assertThat(leaseLostCount()).isEqualTo(leaseLostBefore);
    }

    /** One due event, three rounds starting together, 20 times: exactly one round claims it each time. */
    @RepeatedTest(5)
    void o03ExactlyOneOfThreeConcurrentRoundsClaimsASingleEvent() throws Exception {
        OutboxEventHandler handler = handler(OutboxEventType.RESERVATION_CREATED, this::completeWithEffect);
        for (int round = 0; round < 20; round++) {
            UUID eventId = insertEvent(OutboxEventType.RESERVATION_CREATED, 1);

            List<Integer> claims = runConcurrently(handler, 50);

            assertThat(claims.stream().mapToInt(Integer::intValue).sum()).as("round " + round).isEqualTo(1);
            assertThat(effects(eventId)).isEqualTo(1);
            assertThat(event(eventId)).containsEntry("status", "PROCESSED").containsEntry("attempt_count", 1);
        }
    }

    /** Starts one round per dispatcher on separate worker threads behind a barrier; returns their claim counts. */
    private List<Integer> runConcurrently(OutboxEventHandler handler, int maxPerPoll) throws Exception {
        CyclicBarrier start = new CyclicBarrier(DISPATCHERS);
        List<Future<Integer>> rounds = new ArrayList<>();
        for (int i = 0; i < DISPATCHERS; i++) {
            OutboxDispatcher dispatcher = dispatcher(maxPerPoll, handler);
            rounds.add(WorkerThread.submit(workerTaskScheduler, () -> {
                start.await();
                return dispatcher.runOnce();
            }));
        }
        List<Integer> claims = new ArrayList<>();
        for (Future<Integer> round : rounds) {
            claims.add(WorkerThread.await(round, 60));
        }
        return claims;
    }
}
