package com.flashforge.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.transaction.IllegalTransactionStateException;

import com.flashforge.outbox.application.ClaimedOutboxEvent;
import com.flashforge.outbox.application.OutboxDispatcher;
import com.flashforge.outbox.application.OutboxEventHandlerRegistry;
import com.flashforge.outbox.application.OutboxLeaseLostException;
import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.outbox.infrastructure.OutboxEventRepository.ClaimedRow;
import com.flashforge.shared.correlation.CorrelationId;
import com.flashforge.support.ApiClient;
import com.flashforge.support.Repetitions;
import com.flashforge.support.WorkerThread;

import tools.jackson.databind.json.JsonMapper;

/**
 * OUT-002 and OUT-003 against a real PostgreSQL: the single-event claim with a new lease token (§6.8, ADR-010 §2),
 * crash recovery by lease expiry (O-04, O-14), the token guard on completion (O-05) and on renewal (O-16, outbox
 * part without D0), events without a handler (O-09), events whose handler is not deployed yet (OrderCreated), the
 * completion in the handler's business transaction, and the correlation ID chain (O-11, up to the handler).
 * Retry and dead letter are in {@link OutboxRetryIT}, concurrent dispatchers (O-03) in
 * {@link OutboxDispatcherConcurrencyIT}.
 */
class OutboxDispatcherIT extends OutboxDispatcherTestSupport {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    private int port;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private OutboxEventHandlerRegistry applicationRegistry;

    /**
     * O-09: every catalog type without a handler is marked {@code PROCESSED} by the application's dispatcher, with
     * {@code processed_at}, the lease cleared and one attempt. Since PAY-002 the application registers the
     * {@code OrderCreated} handler, so no type waits any more (its processing is {@code PaymentInitiationIT}).
     */
    @Test
    void o09EventsWithoutAHandlerAreProcessed() {
        assertThat(applicationRegistry.waitingTypes()).isEmpty();
        List<UUID> withoutHandler = new ArrayList<>();
        int age = 100;
        for (OutboxEventType type : OutboxEventType.values()) {
            if (type != OutboxEventType.ORDER_CREATED) {
                withoutHandler.add(insertEvent(type, age--));
            }
        }

        assertThat(runRound(applicationDispatcher)).isEqualTo(withoutHandler.size());

        for (UUID id : withoutHandler) {
            Map<String, Object> event = event(id);
            assertThat(event).containsEntry("status", "PROCESSED").containsEntry("attempt_count", 1)
                    .containsEntry("locked_by", null).containsEntry("locked_at", null)
                    .containsEntry("locked_until", null).containsEntry("last_error", null);
            assertThat(event.get("processed_at")).isNotNull();
        }
        assertThat(runRound(applicationDispatcher)).isZero();
    }

    /**
     * A type whose required handler is not deployed is not claimed at all: it stays {@code PENDING}, unattempted, so
     * it can be neither falsely completed nor retried into {@code DEAD_LETTER} (assumption, Architecture.md §6.8).
     * Shown with a dispatcher without the {@code OrderCreated} handler, as the application ran before PAY-002.
     */
    @Test
    void anEventWhoseHandlerIsNotDeployedWaits() {
        UUID orderCreated = insertEvent(OutboxEventType.ORDER_CREATED, 1_000);
        UUID other = insertEvent(OutboxEventType.RESERVATION_CREATED, 100);
        OutboxDispatcher withoutPaymentHandler = dispatcher();

        assertThat(runRound(withoutPaymentHandler)).isEqualTo(1);

        assertThat(status(other)).isEqualTo("PROCESSED");
        assertThat(event(orderCreated)).containsEntry("status", "PENDING").containsEntry("attempt_count", 0)
                .containsEntry("locked_by", null).containsEntry("processed_at", null);
        assertThat(runRound(withoutPaymentHandler)).isZero();
        assertThat(status(orderCreated)).isEqualTo("PENDING");
    }

    /** The real T1 flow: the {@code ReservationCreated} event of a reservation request is processed (O-09, O-18). */
    @Test
    void theEventOfAReservationRequestIsProcessedByTheDispatcher() {
        UUID eventId = reserveOverHttp("corr-o09-http");
        assertThat(status(eventId)).isEqualTo("PENDING");

        assertThat(runRound(applicationDispatcher)).isEqualTo(1);

        assertThat(event(eventId)).containsEntry("status", "PROCESSED").containsEntry("attempt_count", 1);
        invariantAssertions.assertEveryReservationHasExactlyOneCreatedEvent();
    }

    /**
     * O-11 up to the handler: the correlation ID of the HTTP request is stored with the event and is in the MDC
     * while its handler runs. An event without one gets a new ID; the MDC of the worker thread is empty
     * afterwards. (The chain on to the simulator is O-11 in {@code PaymentInitiationIT}.)
     */
    @Test
    void o11TheHandlerRunsWithTheCorrelationIdOfTheRequest() {
        UUID fromRequest = reserveOverHttp("corr-o11");
        UUID withoutCorrelation = insertEvent(OutboxEventType.RESERVATION_CREATED, 0);
        Map<UUID, String> seen = new ConcurrentHashMap<>();
        OutboxDispatcher dispatcher = dispatcher(handler(OutboxEventType.RESERVATION_CREATED, event -> {
            seen.put(event.id(), MDC.get(CorrelationId.MDC_KEY));
            completeWithEffect(event);
        }));

        String mdcAfterwards = WorkerThread.call(workerTaskScheduler, () -> {
            assertThat(dispatcher.runOnce()).isEqualTo(2);
            return MDC.get(CorrelationId.MDC_KEY);
        });

        assertThat(seen.get(fromRequest)).isEqualTo("corr-o11");
        assertThat(UUID.fromString(seen.get(withoutCorrelation))).isNotNull();
        assertThat(mdcAfterwards).isNull();
        assertThat(jdbcClient.sql("SELECT correlation_id FROM audit_logs WHERE entity_id = :id")
                .param("id", fromRequest).query(String.class).single()).isEqualTo("corr-o11");
    }

    /**
     * The claim (§6.8): one statement leases exactly one event — the earliest due — with {@code PROCESSING}, a new
     * {@code <instanceId>:<uuid>} token, {@code locked_at} and a 30 s lease on the database clock, and
     * {@code attempt_count + 1}. The other due events stay untouched; a second claim takes the next one with
     * another token.
     */
    @Test
    void aClaimLeasesExactlyOneEventWithANewToken() {
        UUID oldest = insertEvent(OutboxEventType.RESERVATION_CREATED, 30);
        UUID second = insertEvent(OutboxEventType.RESERVATION_EXPIRED, 20);
        insertEvent(OutboxEventType.PAYMENT_SUCCEEDED, 10);
        OffsetDateTime before = databaseNow();

        ClaimedRow first = claimAsAnotherWorker();

        assertThat(first.id()).isEqualTo(oldest);
        assertThat(first.attemptCount()).isEqualTo(1);
        assertThat(first.token()).matches("[A-Za-z0-9._-]+-[0-9a-f]{8}:[0-9a-f-]{36}");
        Map<String, Object> claimed = event(oldest);
        assertThat(claimed).containsEntry("status", "PROCESSING").containsEntry("attempt_count", 1)
                .containsEntry("locked_by", first.token());
        assertThat(timestampOf(oldest, "locked_at")).isAfterOrEqualTo(before);
        assertThat(((BigDecimal) claimed.get("lease_seconds")).doubleValue()).isCloseTo(30, within(0.01));
        assertThat(countByStatus("PROCESSING")).isEqualTo(1);
        assertThat(countByStatus("PENDING")).isEqualTo(2);

        ClaimedRow next = claimAsAnotherWorker();
        assertThat(next.id()).isEqualTo(second);
        assertThat(next.token()).isNotEqualTo(first.token());
    }

    /**
     * Only due events are claimed: not a {@code RETRY_SCHEDULED} or {@code PENDING} event whose time has not come,
     * not a {@code PROCESSING} event whose lease is still valid, never {@code PROCESSED} or {@code DEAD_LETTER}.
     */
    @Test
    void onlyDueEventsAreClaimed() {
        UUID future = insertEvent(OutboxEventType.RESERVATION_CREATED, -60);
        UUID retryLater = insertEvent(OutboxEventType.RESERVATION_CREATED, 0);
        jdbcClient.sql("""
                UPDATE outbox_events SET status = 'RETRY_SCHEDULED', next_attempt_at = clock_timestamp() + interval '1 minute',
                       attempt_count = 1 WHERE id = :id
                """).param("id", retryLater).update();
        UUID leased = insertEvent(OutboxEventType.RESERVATION_CREATED, 0);
        claimAsAnotherWorker();
        UUID processed = insertEvent(OutboxEventType.RESERVATION_CREATED, 0);
        jdbcClient.sql("UPDATE outbox_events SET status = 'PROCESSED', processed_at = clock_timestamp() WHERE id = :id")
                .param("id", processed).update();
        UUID deadLetter = insertEvent(OutboxEventType.RESERVATION_CREATED, 0);
        jdbcClient.sql("UPDATE outbox_events SET status = 'DEAD_LETTER', attempt_count = 10 WHERE id = :id")
                .param("id", deadLetter).update();

        assertThat(runRound(applicationDispatcher)).isZero();

        assertThat(status(future)).isEqualTo("PENDING");
        assertThat(status(retryLater)).isEqualTo("RETRY_SCHEDULED");
        assertThat(status(leased)).isEqualTo("PROCESSING");
        assertThat(status(processed)).isEqualTo("PROCESSED");
        assertThat(status(deadLetter)).isEqualTo("DEAD_LETTER");
    }

    /** A round claims at most {@code max-per-poll} events; the rest wait for the next round. */
    @Test
    void aRoundClaimsAtMostMaxPerPollEvents() {
        for (int i = 0; i < 5; i++) {
            insertEvent(OutboxEventType.RESERVATION_CREATED, 10 - i);
        }

        assertThat(runRound(dispatcher(3))).isEqualTo(3);
        assertThat(countByStatus("PROCESSED")).isEqualTo(3);
        assertThat(countByStatus("PENDING")).isEqualTo(2);
        assertThat(runRound(dispatcher(3))).isEqualTo(2);
        assertThat(countByStatus("PROCESSED")).isEqualTo(5);
    }

    /**
     * {@code SKIP LOCKED}: while another transaction holds the oldest due event's row lock, a claim does not wait
     * for it but takes the next event; the locked one is claimed after the lock is released.
     */
    @Test
    void aClaimSkipsAnEventLockedByAnotherTransaction() throws Exception {
        UUID locked = insertEvent(OutboxEventType.RESERVATION_CREATED, 30);
        UUID free = insertEvent(OutboxEventType.RESERVATION_CREATED, 10);

        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            try (PreparedStatement lock = holder.prepareStatement("SELECT id FROM outbox_events WHERE id = ? FOR UPDATE")) {
                lock.setObject(1, locked);
                try (ResultSet rows = lock.executeQuery()) {
                    assertThat(rows.next()).isTrue();
                }
            }
            ClaimedRow claimed = claimAsAnotherWorker();
            assertThat(claimed.id()).isEqualTo(free);
            assertThat(status(locked)).isEqualTo("PENDING");
            holder.rollback();
        }

        assertThat(claimAsAnotherWorker().id()).isEqualTo(locked);
    }

    /**
     * O-04: a worker claims an event and dies before handling it. While the lease is valid nobody takes the
     * event; once it has expired (moved into the past on the database clock) the next round claims it again,
     * counts a second attempt and processes it.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void o04AnEventOfACrashedWorkerIsClaimedAgainAfterItsLeaseExpires() {
        UUID eventId = insertEvent(OutboxEventType.RESERVATION_CREATED, 10);
        ClaimedRow crashed = claimAsAnotherWorker();
        assertThat(crashed.id()).isEqualTo(eventId);

        assertThat(runRound(applicationDispatcher)).isZero();
        assertThat(event(eventId)).containsEntry("status", "PROCESSING").containsEntry("locked_by", crashed.token());

        expireLease(eventId);
        assertThat(runRound(applicationDispatcher)).isEqualTo(1);

        assertThat(event(eventId)).containsEntry("status", "PROCESSED").containsEntry("attempt_count", 2)
                .containsEntry("locked_by", null);
    }

    /**
     * O-14: worker A claims and stops; its lease is moved into the past. Worker B's claim returns the same single
     * event with a new token, a new {@code locked_at} and {@code locked_until}, and {@code attempt_count} one higher;
     * no other event is claimed.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void o14AnExpiredLeaseIsTakenOverWithANewToken() {
        UUID eventId = insertEvent(OutboxEventType.RESERVATION_CREATED, 30);
        UUID other = insertEvent(OutboxEventType.RESERVATION_CREATED, 10);
        ClaimedRow a = claimAsAnotherWorker();
        assertThat(a.id()).isEqualTo(eventId);
        expireLease(eventId);
        OffsetDateTime expiredLockedAt = timestampOf(eventId, "locked_at");
        OffsetDateTime expiredLockedUntil = timestampOf(eventId, "locked_until");

        ClaimedRow b = claimAsAnotherWorker();

        assertThat(b.id()).isEqualTo(eventId);
        assertThat(b.token()).isNotEqualTo(a.token());
        assertThat(b.attemptCount()).isEqualTo(2);
        Map<String, Object> taken = event(eventId);
        assertThat(taken).containsEntry("status", "PROCESSING").containsEntry("locked_by", b.token());
        assertThat(timestampOf(eventId, "locked_at")).isAfter(expiredLockedAt);
        assertThat(timestampOf(eventId, "locked_until")).isAfter(expiredLockedUntil);
        assertThat(status(other)).isEqualTo("PENDING");
        assertThat(countByStatus("PROCESSING")).isEqualTo(1);
    }

    /**
     * O-05: A claims; its lease expires; B claims. A's completion — business effect and {@code PROCESSED} in one
     * transaction — changes no outbox row, throws, and rolls back A's effect too. B then completes with its effect:
     * exactly one effect.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void o05TheCompletionOfAStaleOwnerRollsBackItsBusinessEffect() {
        UUID eventId = insertEvent(OutboxEventType.RESERVATION_CREATED, 10);
        ClaimedOutboxEvent a = asEvent(claimAsAnotherWorker());
        expireLease(eventId);
        ClaimedOutboxEvent b = asEvent(claimAsAnotherWorker());

        assertThatThrownBy(() -> completeWithEffect(a)).isInstanceOf(OutboxLeaseLostException.class);

        assertThat(effects(eventId)).isZero();
        assertThat(event(eventId)).containsEntry("status", "PROCESSING").containsEntry("locked_by", b.leaseToken());

        completeWithEffect(b);
        assertThat(effects(eventId)).isEqualTo(1);
        assertThat(event(eventId)).containsEntry("status", "PROCESSED").containsEntry("locked_by", null);
    }

    /**
     * O-05 with two dispatchers: A's handler is held right before its transaction; its lease expires and B's round
     * handles the event (effect + {@code PROCESSED}). When A continues, its completion changes no row, its effect is
     * rolled back, nothing else is written and the lost lease is counted. Exactly one effect remains.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void o05ALateDispatcherDiscardsItsResult() throws Exception {
        UUID eventId = insertEvent(OutboxEventType.RESERVATION_CREATED, 10);
        CountDownLatch aHolding = new CountDownLatch(1);
        CountDownLatch releaseA = new CountDownLatch(1);
        List<String> tokens = new CopyOnWriteArrayList<>();
        OutboxDispatcher a = dispatcher(1, handler(OutboxEventType.RESERVATION_CREATED, event -> {
            tokens.add(event.leaseToken());
            aHolding.countDown();
            await(releaseA);
            completeWithEffect(event);
        }));
        OutboxDispatcher b = dispatcher(1, handler(OutboxEventType.RESERVATION_CREATED, event -> {
            tokens.add(event.leaseToken());
            completeWithEffect(event);
        }));
        double leaseLostBefore = leaseLostCount();

        Future<Integer> roundA = WorkerThread.submit(workerTaskScheduler, a::runOnce);
        assertThat(aHolding.await(10, TimeUnit.SECONDS)).isTrue();
        expireLease(eventId);
        assertThat(runRound(b)).isEqualTo(1);
        assertThat(effects(eventId)).isEqualTo(1);
        releaseA.countDown();
        assertThat(WorkerThread.await(roundA, 30)).isEqualTo(1);

        assertThat(tokens).hasSize(2).doesNotHaveDuplicates();
        assertThat(effects(eventId)).isEqualTo(1);
        assertThat(event(eventId)).containsEntry("status", "PROCESSED").containsEntry("attempt_count", 2)
                .containsEntry("last_error", null);
        assertThat(leaseLostCount()).isEqualTo(leaseLostBefore + 1);
    }

    /**
     * The completion belongs to the handler's business transaction: a failure after {@code markProcessed} in the
     * same transaction rolls back both, and the event is scheduled for a retry instead of being {@code PROCESSED}.
     */
    @Test
    void theCompletionCommitsOnlyWithTheBusinessTransaction() {
        UUID eventId = insertEvent(OutboxEventType.RESERVATION_CREATED, 10);
        OutboxDispatcher dispatcher = dispatcher(handler(OutboxEventType.RESERVATION_CREATED, event -> inTransaction(() -> {
            writeEffect(event.id());
            completion.markProcessed(event);
            throw new IllegalStateException("business failure after the completion");
        })));

        assertThat(runRound(dispatcher)).isEqualTo(1);

        assertThat(effects(eventId)).isZero();
        assertThat(event(eventId)).containsEntry("status", "RETRY_SCHEDULED").containsEntry("processed_at", null)
                .containsEntry("last_error", "IllegalStateException: business failure after the completion");
    }

    /** The completion and the renewal never open a transaction of their own. */
    @Test
    void theCompletionAndTheRenewalRefuseToRunOutsideATransaction() {
        insertEvent(OutboxEventType.RESERVATION_CREATED, 10);
        ClaimedOutboxEvent claimed = asEvent(claimAsAnotherWorker());

        assertThatThrownBy(() -> completion.markProcessed(claimed)).isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> completion.renewLease(claimed)).isInstanceOf(IllegalTransactionStateException.class);
        assertThat(status(claimed.id())).isEqualTo("PROCESSING");
    }

    /**
     * Lease renewal before an external call (ADR-010 §3): with a valid lease and its own token, the owner extends
     * {@code locked_until} to 30 s from now on the database clock.
     */
    @Test
    void theOwnerRenewsAValidLease() {
        UUID eventId = insertEvent(OutboxEventType.RESERVATION_CREATED, 10);
        ClaimedOutboxEvent claimed = asEvent(claimAsAnotherWorker());
        jdbcClient.sql("UPDATE outbox_events SET locked_until = clock_timestamp() + interval '2 seconds' WHERE id = :id")
                .param("id", eventId).update();
        OffsetDateTime before = databaseNow();

        inTransaction(() -> completion.renewLease(claimed));

        assertThat(timestampOf(eventId, "locked_until")).isAfterOrEqualTo(before.plusSeconds(30));
        assertThat(event(eventId)).containsEntry("locked_by", claimed.leaseToken()).containsEntry("status", "PROCESSING");
    }

    /**
     * O-16, outbox part (the D0 attempt update comes with PAY-002): (a) A's lease expired and B claimed the event —
     * A's renewal changes no row and throws, so its transaction rolls back (a write in it too) and A must not call
     * out; B's token and lease are unchanged. (b) A's lease expired and nobody claimed — the expired lease is not
     * revived, even with the same token; the event stays open for the next claim.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void o16ALostOrExpiredLeaseIsNotRenewed() {
        UUID eventId = insertEvent(OutboxEventType.RESERVATION_CREATED, 10);
        ClaimedOutboxEvent a = asEvent(claimAsAnotherWorker());
        expireLease(eventId);

        // (b) expired, nobody claimed
        assertThatThrownBy(() -> inTransaction(() -> {
            writeEffect(eventId);
            completion.renewLease(a);
        })).isInstanceOf(OutboxLeaseLostException.class);
        assertThat(effects(eventId)).isZero();
        assertThat(event(eventId)).containsEntry("locked_by", a.leaseToken());
        assertThat(timestampOf(eventId, "locked_until")).isBefore(databaseNow());

        // (a) B claimed
        ClaimedOutboxEvent b = asEvent(claimAsAnotherWorker());
        OffsetDateTime ownedUntil = timestampOf(eventId, "locked_until");
        assertThatThrownBy(() -> inTransaction(() -> completion.renewLease(a)))
                .isInstanceOf(OutboxLeaseLostException.class);
        assertThat(event(eventId)).containsEntry("locked_by", b.leaseToken());
        assertThat(timestampOf(eventId, "locked_until")).isEqualTo(ownedUntil);
    }

    private UUID reserveOverHttp(String correlationId) {
        testData.createUser("outbox@example.test", "CUSTOMER", "customer-test-password");
        UUID productId = testData.createProductWithStock(10);
        UUID campaignId = testData.createActiveCampaign(productId, new BigDecimal("49.90"));
        try (ApiClient customer = new ApiClient(port).login("outbox@example.test", "customer-test-password")) {
            HttpResponse<String> response = customer.post("/api/v1/reservations", "{\"campaignId\":\"" + campaignId
                    + "\",\"items\":[{\"productId\":\"" + productId + "\",\"quantity\":1}]}",
                    "Idempotency-Key", "key-" + correlationId, "X-Correlation-ID", correlationId);
            assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
            UUID reservationId = UUID.fromString(JSON.readTree(response.body()).get("reservationId").asString());
            return jdbcClient.sql("SELECT id FROM outbox_events WHERE aggregate_id = :id AND event_type = 'ReservationCreated'")
                    .param("id", reservationId).query(UUID.class).single();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new AssertionError("latch not released");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    private static org.assertj.core.data.Offset<Double> within(double offset) {
        return org.assertj.core.data.Offset.offset(offset);
    }}
