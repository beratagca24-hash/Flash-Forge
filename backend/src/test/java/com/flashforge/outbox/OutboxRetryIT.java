package com.flashforge.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.flashforge.outbox.application.NonRetryableOutboxEventException;
import com.flashforge.outbox.application.OutboxDispatcher;
import com.flashforge.outbox.application.OutboxEventHandler;
import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.outbox.infrastructure.OutboxEventRepository.ClaimedRow;
import com.flashforge.support.WorkerThread;

/**
 * OUT-004 against a real PostgreSQL: a failed attempt is scheduled again with backoff and jitter (O-07; the outbox
 * side of O-12 — classifying a gateway failure as "not sent" is the payment handler's job, PAY-002), the attempt
 * limit and permanent failures lead to {@code DEAD_LETTER} (the dispatcher side of O-06; replay is OUT-005), and
 * {@code last_error} is bounded and free of database row values. Every failure write carries the lease token.
 */
class OutboxRetryIT extends OutboxDispatcherTestSupport {

    /**
     * O-07: a temporary failure on the first attempt → {@code RETRY_SCHEDULED}, lease released, {@code last_error}
     * written, {@code next_attempt_at} = clock + 10 s ± 20 %; the same round does not take it again. Once due, the
     * next attempt (2) succeeds and the event is {@code PROCESSED}.
     */
    @Test
    void o07ATemporaryFailureIsRetriedWithBackoffAndJitter() {
        UUID eventId = insertEvent(OutboxEventType.RESERVATION_CREATED, 10);
        AtomicInteger calls = new AtomicInteger();
        OutboxDispatcher dispatcher = dispatcher(handler(OutboxEventType.RESERVATION_CREATED, event -> {
            if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("simulated: connection refused, request not sent");
            }
            completeWithEffect(event);
        }));

        assertThat(runRound(dispatcher)).isEqualTo(1);

        Map<String, Object> retry = event(eventId);
        assertThat(retry).containsEntry("status", "RETRY_SCHEDULED").containsEntry("attempt_count", 1)
                .containsEntry("locked_by", null).containsEntry("locked_at", null).containsEntry("locked_until", null)
                .containsEntry("processed_at", null)
                .containsEntry("last_error", "IllegalStateException: simulated: connection refused, request not sent");
        assertThat(retryDelaySeconds(retry)).isBetween(8.0, 12.0);
        assertThat(runRound(dispatcher)).isZero();
        assertThat(calls).hasValue(1);

        makeDue(eventId);
        assertThat(runRound(dispatcher)).isEqualTo(1);

        assertThat(event(eventId)).containsEntry("status", "PROCESSED").containsEntry("attempt_count", 2);
        assertThat(effects(eventId)).isEqualTo(1);
    }

    /** The delay doubles per attempt: a failure of attempt 3 waits 40 s ± 20 %; of attempt 8, the 5 min cap ± 20 %. */
    @Test
    void theDelayGrowsWithTheAttemptAndIsCapped() {
        UUID third = insertEvent(OutboxEventType.RESERVATION_CREATED, 20);
        UUID eighth = insertEvent(OutboxEventType.RESERVATION_EXPIRED, 10);
        jdbcClient.sql("UPDATE outbox_events SET attempt_count = 2 WHERE id = :id").param("id", third).update();
        jdbcClient.sql("UPDATE outbox_events SET attempt_count = 7 WHERE id = :id").param("id", eighth).update();
        OutboxDispatcher dispatcher = dispatcher(alwaysFailing(OutboxEventType.RESERVATION_CREATED),
                alwaysFailing(OutboxEventType.RESERVATION_EXPIRED));

        assertThat(runRound(dispatcher)).isEqualTo(2);

        assertThat(event(third)).containsEntry("status", "RETRY_SCHEDULED").containsEntry("attempt_count", 3);
        assertThat(retryDelaySeconds(event(third))).isBetween(32.0, 48.0);
        assertThat(event(eighth)).containsEntry("status", "RETRY_SCHEDULED").containsEntry("attempt_count", 8);
        assertThat(retryDelaySeconds(event(eighth))).isBetween(240.0, 360.0);
    }

    /**
     * Dispatcher side of O-06: a failure of the 10th attempt → {@code DEAD_LETTER}, lease released,
     * {@code last_error} kept, the dead-letter counter (alarm metric) incremented; no round claims it again.
     */
    @Test
    void aFailureOfTheLastAttemptMovesTheEventToDeadLetter() {
        UUID eventId = insertEvent(OutboxEventType.RESERVATION_CREATED, 10);
        jdbcClient.sql("UPDATE outbox_events SET status = 'RETRY_SCHEDULED', attempt_count = 9 WHERE id = :id")
                .param("id", eventId).update();
        double deadLettersBefore = deadLetterCount();

        assertThat(runRound(dispatcher(alwaysFailing(OutboxEventType.RESERVATION_CREATED)))).isEqualTo(1);

        assertThat(event(eventId)).containsEntry("status", "DEAD_LETTER").containsEntry("attempt_count", 10)
                .containsEntry("locked_by", null).containsEntry("locked_at", null).containsEntry("locked_until", null)
                .containsEntry("processed_at", null).containsEntry("last_error", "IllegalStateException: always fails");
        assertThat(deadLetterCount()).isEqualTo(deadLettersBefore + 1);
        assertThat(runRound(dispatcher(alwaysFailing(OutboxEventType.RESERVATION_CREATED)))).isZero();
    }

    /**
     * Dispatcher side of O-06, poison event (§6.8: "claim anında {@code attempt_count > 10}"): an event whose
     * previous attempts never finished (lease expired each time) is dead-lettered when a claim makes it attempt 11,
     * without running its handler again.
     */
    @Test
    void aClaimBeyondTheAttemptLimitDeadLettersWithoutRunningTheHandler() {
        UUID eventId = insertEvent(OutboxEventType.RESERVATION_CREATED, 10);
        claimAsAnotherWorker();
        jdbcClient.sql("UPDATE outbox_events SET attempt_count = 10 WHERE id = :id").param("id", eventId).update();
        expireLease(eventId);
        AtomicInteger calls = new AtomicInteger();
        double deadLettersBefore = deadLetterCount();

        assertThat(runRound(dispatcher(handler(OutboxEventType.RESERVATION_CREATED, event -> {
            calls.incrementAndGet();
            completeWithEffect(event);
        })))).isEqualTo(1);

        assertThat(calls).hasValue(0);
        assertThat(effects(eventId)).isZero();
        Map<String, Object> dead = event(eventId);
        assertThat(dead).containsEntry("status", "DEAD_LETTER").containsEntry("attempt_count", 11)
                .containsEntry("locked_by", null);
        assertThat((String) dead.get("last_error")).contains("Attempt 11 exceeds the limit of 10");
        assertThat(deadLetterCount()).isEqualTo(deadLettersBefore + 1);
    }

    /** A permanent failure ({@link NonRetryableOutboxEventException}) → {@code DEAD_LETTER} on the first attempt. */
    @Test
    void aPermanentFailureDeadLettersAtOnce() {
        UUID eventId = insertEvent(OutboxEventType.RESERVATION_CREATED, 10);

        runRound(dispatcher(handler(OutboxEventType.RESERVATION_CREATED, event -> {
            throw new NonRetryableOutboxEventException("simulated: request rejected as invalid");
        })));

        assertThat(event(eventId)).containsEntry("status", "DEAD_LETTER").containsEntry("attempt_count", 1)
                .containsEntry("last_error",
                        "NonRetryableOutboxEventException: simulated: request rejected as invalid");
    }

    /** A handler that returns without a committed completion has failed: the event is scheduled again. */
    @Test
    void aHandlerThatDoesNotCompleteTheEventCountsAsAFailure() {
        UUID eventId = insertEvent(OutboxEventType.RESERVATION_CREATED, 10);

        runRound(dispatcher(handler(OutboxEventType.RESERVATION_CREATED, event -> writeEffect(event.id()))));

        assertThat(event(eventId)).containsEntry("status", "RETRY_SCHEDULED")
                .containsEntry("last_error", "IllegalStateException: The handler returned without completing the event");
    }

    /**
     * {@code last_error} is at most 1000 characters and carries no database row values: a database failure is
     * stored as exception type and SQLSTATE only, although its message quotes the failing row.
     */
    @Test
    void lastErrorIsBoundedAndHasNoDatabaseRowValues() {
        UUID longMessage = insertEvent(OutboxEventType.RESERVATION_CREATED, 20);
        UUID databaseFailure = insertEvent(OutboxEventType.RESERVATION_EXPIRED, 10);
        OutboxDispatcher dispatcher = dispatcher(
                handler(OutboxEventType.RESERVATION_CREATED, event -> {
                    throw new IllegalStateException("x".repeat(5_000));
                }),
                handler(OutboxEventType.RESERVATION_EXPIRED, event -> inTransaction(() -> jdbcClient.sql("""
                        INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, schema_version, payload,
                                                   status)
                        VALUES (gen_random_uuid(), 'RESERVATION', gen_random_uuid(), 'ReservationExpired', 1,
                                '{"secret": "row-value-must-not-leak"}'::jsonb, 'NOT_A_STATUS')
                        """).update())));

        assertThat(runRound(dispatcher)).isEqualTo(2);

        String truncated = (String) event(longMessage).get("last_error");
        assertThat(truncated).hasSize(1000).startsWith("IllegalStateException: xxx");
        String fromDatabase = (String) event(databaseFailure).get("last_error");
        assertThat(fromDatabase).contains("SQLSTATE 23514").doesNotContain("row-value-must-not-leak");
        assertThat(status(databaseFailure)).isEqualTo("RETRY_SCHEDULED");
    }

    /**
     * The failure write carries the token too: A's handler fails after A's lease expired and B claimed the event.
     * A's retry write changes no row and is counted as a lost lease; B still owns the event.
     */
    @Test
    void theFailureOfAStaleOwnerIsNotWritten() throws Exception {
        UUID eventId = insertEvent(OutboxEventType.RESERVATION_CREATED, 10);
        CountDownLatch aHolding = new CountDownLatch(1);
        CountDownLatch releaseA = new CountDownLatch(1);
        OutboxDispatcher a = dispatcher(1, handler(OutboxEventType.RESERVATION_CREATED, event -> {
            aHolding.countDown();
            try {
                releaseA.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("late failure");
        }));
        double leaseLostBefore = leaseLostCount();

        Future<Integer> roundA = WorkerThread.submit(workerTaskScheduler, a::runOnce);
        assertThat(aHolding.await(10, TimeUnit.SECONDS)).isTrue();
        expireLease(eventId);
        ClaimedRow b = claimAsAnotherWorker();
        releaseA.countDown();
        WorkerThread.await(roundA, 30);

        assertThat(event(eventId)).containsEntry("status", "PROCESSING").containsEntry("locked_by", b.token())
                .containsEntry("attempt_count", 2).containsEntry("last_error", null);
        assertThat(leaseLostCount()).isEqualTo(leaseLostBefore + 1);
    }

    private static OutboxEventHandler alwaysFailing(OutboxEventType type) {
        return handler(type, event -> {
            throw new IllegalStateException("always fails");
        });
    }

    private void makeDue(UUID eventId) {
        jdbcClient.sql("UPDATE outbox_events SET next_attempt_at = clock_timestamp() - interval '1 second' WHERE id = :id")
                .param("id", eventId).update();
    }

    private static double retryDelaySeconds(Map<String, Object> event) {
        return ((BigDecimal) event.get("retry_delay_seconds")).doubleValue();
    }}
