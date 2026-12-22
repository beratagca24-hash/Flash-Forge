package com.flashforge.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.flashforge.support.ApiClient;
import com.flashforge.support.InvariantAssertions.StockSnapshot;
import com.flashforge.support.PostgresIntegrationTest;

import tools.jackson.databind.json.JsonMapper;

/**
 * TEST-003: the overselling test at use-case level (TestingStrategy.md §3.2), through the real path: HTTP,
 * session and CSRF, {@code IdempotentCommandExecutor}, the conditional stock update, the reservation insert and the
 * {@code ReservationCreated} outbox event, on a real PostgreSQL with the production pool size (20).
 *
 * <p>100 units of stock, 1,000 single-unit requests from 1,000 different customers, each with its own key. All
 * requests wait behind one gate and are released together. Exactly 100 must succeed and 900 must be refused with
 * {@code 409 INSUFFICIENT_STOCK}; the database must hold 100 reservations, {@code reserved_quantity = 100}, 100
 * {@code PENDING} {@code ReservationCreated} events and 100 idempotency records, and the invariants of §3.1 hold.
 *
 * <p><b>{@code 503 SERVICE_BUSY}.</b> The hot inventory row and the 20 connections may, on a slow machine, make a
 * request exceed {@code lock_timeout} through all its retries. The API contract (ApiSpecification.md §7) says the
 * client then tries again with the <i>same</i> key after {@code Retry-After}; this client does so. Such a retry is
 * safe because a failed transaction leaves nothing behind, and it does not
 * weaken the test: the outcome of every key is still checked against the database.
 *
 * <p><b>Refused connections.</b> 1,000 connections opened at the same moment overflow the operating system's
 * accept backlog of the test server (on Windows a full backlog is answered with a reset, and the backlog cannot
 * be raised far enough). Such a request never reached the application, so the client connects again after a
 * short random pause. Every other network error fails the test. Both retry counts are logged.
 */
class ReservationOversellingIT extends PostgresIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(ReservationOversellingIT.class);

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PATH = "/api/v1/reservations";
    private static final String PASSWORD = "customer-test-password";
    private static final BigDecimal SALE_PRICE = new BigDecimal("79.90");
    private static final int STOCK = 100;
    private static final int REQUESTS = 1_000;
    private static final int PARALLEL_LOGINS = 32;
    private static final int MAX_ATTEMPTS_PER_KEY = 20;
    private static final long TIMEOUT_SECONDS = 120;

    @LocalServerPort
    private int port;

    @Test
    void thousandCustomersCompetingForOneHundredUnitsNeverOversell() throws Exception {
        UUID productId = testData.createProductWithStock(STOCK);
        UUID campaignId = testData.createActiveCampaign(productId, SALE_PRICE);
        List<Session> sessions = logIn(testData.createCustomers("t003", REQUESTS, PASSWORD));
        String body = "{\"campaignId\":\"" + campaignId + "\",\"items\":[{\"productId\":\"" + productId
                + "\",\"quantity\":1}]}";
        Retries retries = new Retries();

        List<Outcome> outcomes;
        try (HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            outcomes = runTogether(REQUESTS, index -> reserveUntilAnswered(http, sessions.get(index),
                    "t003-key-" + index, "t003-corr-" + index, body, retries));
        }
        log.info("TEST-003: {} requests; retried {} times after 503 SERVICE_BUSY, {} times after a refused connection",
                REQUESTS, retries.serviceBusy.get(), retries.connectionRefused.get());

        List<Outcome> succeeded = outcomes.stream().filter(outcome -> outcome.status() == 201).toList();
        List<Outcome> refused = outcomes.stream().filter(outcome -> outcome.status() == 409).toList();
        assertThat(succeeded).as("successful reservations").hasSize(STOCK);
        assertThat(refused).as("refused reservations").hasSize(REQUESTS - STOCK)
                .allSatisfy(outcome -> assertThat(outcome.body()).contains("\"code\":\"INSUFFICIENT_STOCK\""));

        // Database state, not the responses, is the evidence (TestingStrategy.md §3.1).
        StockSnapshot stock = invariantAssertions.stockOf(productId);
        assertThat(stock.onHand()).isEqualTo(STOCK);
        assertThat(stock.reserved()).as("reserved_quantity").isEqualTo(STOCK);
        assertThat(count("SELECT count(*) FROM reservations WHERE status = 'ACTIVE'")).isEqualTo(STOCK);
        assertThat(count("SELECT count(DISTINCT customer_id) FROM reservations")).isEqualTo(STOCK);
        assertThat(count("SELECT coalesce(sum(quantity), 0) FROM reservation_items")).isEqualTo(STOCK);
        assertThat(count("""
                SELECT count(*) FROM outbox_events
                 WHERE event_type = 'ReservationCreated' AND status = 'PENDING' AND attempt_count = 0
                   AND processed_at IS NULL AND locked_by IS NULL
                """)).as("PENDING ReservationCreated events").isEqualTo(STOCK);
        assertThat(count("SELECT count(*) FROM outbox_events")).isEqualTo(STOCK);
        assertThat(count("SELECT count(*) FROM idempotency_records WHERE response_status = 201")).isEqualTo(STOCK);
        assertThat(count("SELECT count(*) FROM idempotency_records")).isEqualTo(STOCK);

        // The successful responses are exactly the stored reservations, and each event carries its request's
        // correlation ID.
        Set<UUID> answered = new HashSet<>();
        succeeded.forEach(outcome -> answered.add(
                UUID.fromString(JSON.readTree(outcome.body()).get("reservationId").asString())));
        assertThat(answered).containsExactlyInAnyOrderElementsOf(
                jdbcClient.sql("SELECT id FROM reservations").query(UUID.class).list());
        assertThat(count("""
                SELECT count(*) FROM outbox_events e JOIN reservations r ON r.id = e.aggregate_id
                 WHERE e.correlation_id IS NOT NULL AND e.correlation_id = r.correlation_id
                   AND e.correlation_id LIKE 't003-corr-%'
                """)).isEqualTo(STOCK);

        invariantAssertions.assertNoInventoryRowViolatesStockBounds();
        invariantAssertions.assertReservedQuantityMatchesHoldingReservations();
        invariantAssertions.assertQuotaHeldMatchesHoldingReservations();
        invariantAssertions.assertEveryReservationHasExactlyOneCreatedEvent();
    }

    /**
     * Sends the request until it has an answer other than {@code 503}, always with the same key, as the API
     * contract prescribes for {@code 503 SERVICE_BUSY} ({@code Retry-After}). A refused connection is tried again
     * after a short random pause: the request never reached the server. Any other network error fails the test.
     */
    private Outcome reserveUntilAnswered(HttpClient http, Session session, String key, String correlationId,
            String body, Retries retries) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + PATH))
                .timeout(Duration.ofSeconds(60))
                .header("Content-Type", "application/json")
                .header("Cookie", session.cookieHeader())
                .header("X-XSRF-TOKEN", session.csrfToken())
                .header("Idempotency-Key", key)
                .header("X-Correlation-ID", correlationId)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        for (int attempt = 1; ; attempt++) {
            try {
                HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() != 503 || attempt == MAX_ATTEMPTS_PER_KEY) {
                    return new Outcome(response.statusCode(), response.body());
                }
                retries.serviceBusy.incrementAndGet();
                long retryAfter = response.headers().firstValueAsLong("Retry-After").orElse(1);
                Thread.sleep(Duration.ofSeconds(retryAfter));
            } catch (ConnectException refused) {
                if (attempt == MAX_ATTEMPTS_PER_KEY) {
                    throw refused;
                }
                retries.connectionRefused.incrementAndGet();
                Thread.sleep(Duration.ofMillis(ThreadLocalRandom.current().nextLong(50, 251)));
            }
        }
    }

    /** Logs every customer in (bounded parallelism) and keeps only the session and CSRF cookies. */
    private List<Session> logIn(List<String> emails) throws Exception {
        Semaphore permits = new Semaphore(PARALLEL_LOGINS);
        List<Future<Session>> futures = new ArrayList<>(emails.size());
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (String email : emails) {
                futures.add(executor.submit(() -> {
                    permits.acquire();
                    try (ApiClient client = new ApiClient(port).login(email, PASSWORD)) {
                        return new Session(client.cookieHeader(), client.csrfToken());
                    } finally {
                        permits.release();
                    }
                }));
            }
            List<Session> sessions = new ArrayList<>(emails.size());
            for (Future<Session> future : futures) {
                sessions.add(future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            }
            return sessions;
        }
    }

    /** Starts every request on its own virtual thread behind one gate and returns the outcomes in order. */
    private static List<Outcome> runTogether(int count, IndexedCall call) throws Exception {
        CountDownLatch ready = new CountDownLatch(count);
        CountDownLatch gate = new CountDownLatch(1);
        List<Future<Outcome>> futures = new ArrayList<>(count);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                for (int i = 0; i < count; i++) {
                    int index = i;
                    futures.add(executor.submit((Callable<Outcome>) () -> {
                        ready.countDown();
                        gate.await();
                        return call.run(index);
                    }));
                }
                assertThat(ready.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).as("all requests at the gate").isTrue();
            } finally {
                // Always open the gate, so that closing the executor cannot hang.
                gate.countDown();
            }
            List<Outcome> outcomes = new ArrayList<>(count);
            for (Future<Outcome> future : futures) {
                outcomes.add(future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            }
            return outcomes;
        }
    }

    private long count(String sql) {
        return jdbcClient.sql(sql).query(Long.class).single();
    }

    @FunctionalInterface
    private interface IndexedCall {
        Outcome run(int index) throws Exception;
    }

    private record Session(String cookieHeader, String csrfToken) {
    }

    private record Outcome(int status, String body) {
    }

    private static final class Retries {
        private final AtomicInteger serviceBusy = new AtomicInteger();
        private final AtomicInteger connectionRefused = new AtomicInteger();
    }
}
