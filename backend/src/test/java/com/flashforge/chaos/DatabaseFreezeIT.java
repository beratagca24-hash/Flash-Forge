package com.flashforge.chaos;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.flashforge.support.ApiClient;
import com.flashforge.support.DatabaseFreeze;
import com.flashforge.support.InvariantAssertions.StockSnapshot;
import com.flashforge.support.WorkerThread;

import tools.jackson.databind.json.JsonMapper;

/**
 * The database stops answering without closing a connection ({@link DatabaseFreeze}; ADR-011, 28.12.2026 addendum).
 * Neither {@code statement_timeout} nor {@code lock_timeout} helps then, because the server itself would have to end
 * the wait: only the driver's {@code socketTimeout} does. Both tests get their answer while the database is still
 * frozen; without the limit they would wait for as long as it is.
 *
 * <p>The network limits are the ones of production. Only the HTTP pool's connection timeout is shorter (1 s instead of
 * 3 s), so that the request ends well before the test client gives up. Own Spring context, hence its own container.
 */
@TestPropertySource(properties = "flashforge.datasource.http.connection-timeout=1000")
class DatabaseFreezeIT extends ChaosTestSupport {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PATH = "/api/v1/reservations";
    private static final String EMAIL = "customer@example.test";
    private static final String PASSWORD = "customer-test-password";

    /** When {@link ApiClient} gives up as well; a request needs about 9 s. */
    private static final long REQUEST_SECONDS = 15;

    /** socketTimeout of the worker pool, and a margin. */
    private static final long ROUND_SECONDS = 30;

    @LocalServerPort
    private int port;

    @Autowired
    private PostgreSQLContainer postgres;

    /**
     * The database freezes while a reservation is inside its transaction, at the outbox insert. The request, and one
     * that arrives later, get {@code 503 SERVICE_BUSY} during the freeze. Afterwards both keys work: PostgreSQL has
     * rolled the cut-off transaction back, so there is one reservation per key and no replay.
     */
    @Test
    void requestsAreAnsweredWhileTheDatabaseIsFrozenAndTheirKeysWorkAfterwards() throws Exception {
        UUID customerId = testData.createUser(EMAIL, "CUSTOMER", PASSWORD);
        UUID productId = testData.createProductWithStock(STOCK);
        UUID campaignId = testData.createActiveCampaign(productId, UNIT_PRICE);
        String body = "{\"campaignId\":\"" + campaignId + "\",\"items\":[{\"productId\":\"" + productId
                + "\",\"quantity\":2}]}";
        try (ApiClient customer = new ApiClient(port).login(EMAIL, PASSWORD)) {
            chaosDb.installGate("outbox_events", "INSERT", "NEW.event_type = 'ReservationCreated'");
            CompletableFuture<HttpResponse<String>> cutOff = CompletableFuture.supplyAsync(
                    () -> customer.post(PATH, body, "Idempotency-Key", "key-cut-off"));
            chaosDb.awaitGatedBackend();

            try (DatabaseFreeze freeze = DatabaseFreeze.start(postgres)) {
                CompletableFuture<HttpResponse<String>> late = CompletableFuture.supplyAsync(
                        () -> customer.post(PATH, body, "Idempotency-Key", "key-during-freeze"));

                assertServiceBusy(late.get(REQUEST_SECONDS, TimeUnit.SECONDS));
                assertServiceBusy(cutOff.get(REQUEST_SECONDS, TimeUnit.SECONDS));
                assertThat(freeze.isFrozen()).as("answered during the freeze").isTrue();
            }
            chaosDb.removeGate();

            for (String key : new String[] {"key-cut-off", "key-during-freeze"}) {
                HttpResponse<String> retried = customer.post(PATH, body, "Idempotency-Key", key);
                assertThat(retried.statusCode()).as(retried.body()).isEqualTo(201);
                assertThat(retried.headers().firstValue("Idempotent-Replayed")).isEmpty();
            }
        }
        assertThat(jdbcClient.sql("SELECT count(*) FROM reservations").query(Long.class).single()).isEqualTo(2);
        assertThat(stock(productId)).isEqualTo(new StockSnapshot(STOCK, 4));
        assertThat(invariantAssertions.quotaHeld(campaignId, productId, customerId)).isEqualTo(4);
        assertAllInvariants();
    }

    /**
     * The database freezes in the middle of T3. The round ends during the freeze and counts as a failure; the next
     * one, after it, releases the stock once.
     */
    @Test
    void aWorkerRoundEndsWhileTheDatabaseIsFrozenAndTheNextOneDoesItsWorkOnce() {
        DueReservation due = dueReservation(2);
        double failedBefore = expiryRuns("failure");
        chaosDb.installGate("outbox_events", "INSERT", "NEW.event_type = 'ReservationExpired'");
        Future<Integer> round = WorkerThread.submit(workerTaskScheduler, expiryWorker::runOnce);
        chaosDb.awaitGatedBackend();

        try (DatabaseFreeze freeze = DatabaseFreeze.start(postgres)) {
            assertThat(WorkerThread.await(round, ROUND_SECONDS)).isZero();
            assertThat(freeze.isFrozen()).as("ended during the freeze").isTrue();
        }
        chaosDb.removeGate();
        assertThat(expiryRuns("failure")).isEqualTo(failedBefore + 1);

        assertThat(runExpiry()).isEqualTo(1);
        assertThat(runExpiry()).isZero();
        assertThat(reservationStatus(due.reservationId())).isEqualTo("EXPIRED");
        assertThat(expiredEvents(due.reservationId())).isEqualTo(1);
        assertThat(stock(due.productId())).isEqualTo(new StockSnapshot(STOCK, 0));
        assertAllInvariants();
    }

    private static void assertServiceBusy(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(503);
        assertThat(response.headers().firstValue("Retry-After")).hasValue("1");
        assertThat(JSON.readTree(response.body()).get("code").asString()).isEqualTo("SERVICE_BUSY");
    }
}
