package com.flashforge.shared.idempotency;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import com.flashforge.shared.correlation.CorrelationId;
import com.flashforge.support.ApiClient;
import com.flashforge.support.PostgresIntegrationTest;
import com.flashforge.support.WorkerThread;

/**
 * OPS-006: the idempotency cleanup against a real PostgreSQL. Only records whose {@code expires_at} has passed are
 * deleted, and until then an expired record is still replayed (I-13). Deletion runs in batches of 1000 with
 * {@code SKIP LOCKED}, each batch with its own correlation ID (ADR-010 §5).
 *
 * <p>The schedule is off in the test profile; runs go through {@link IdempotencyCleanupWorker#runOnce} on a worker
 * scheduler thread. Expiry times are set relative to the database clock (ADR-009).
 */
@ExtendWith(OutputCaptureExtension.class)
class IdempotencyCleanupIT extends PostgresIntegrationTest {

    private static final String PATH = "/api/v1/reservations";
    private static final String PASSWORD = "customer-test-password";
    private static final Pattern BATCH_LOG =
            Pattern.compile("\\[([0-9a-f-]{36})\\] .*Deleted (\\d+) expired idempotency records");

    @LocalServerPort
    private int port;

    @Autowired
    private IdempotencyCleanupWorker cleanup;

    @Autowired
    @Qualifier("workerTaskScheduler")
    private ThreadPoolTaskScheduler workerTaskScheduler;

    @Autowired
    private DataSource dataSource;

    /**
     * I-13: of two records, only the one whose {@code expires_at} has passed is deleted. Before the cleanup, the
     * expired record is still replayed. After it, the key is free again: the same request makes a new reservation
     * (the known limit of ADR-007, beyond the 24-hour retention).
     */
    @Test
    void i13OnlyExpiredRecordsAreDeletedAndAreReplayedUntilThen() {
        testData.createUser("customer@example.test", "CUSTOMER", PASSWORD);
        UUID productId = testData.createProductWithStock(10);
        UUID campaignId = testData.createActiveCampaign(productId, new BigDecimal("99.90"));
        String body = "{\"campaignId\":\"" + campaignId + "\",\"items\":[{\"productId\":\"" + productId
                + "\",\"quantity\":1}]}";
        try (ApiClient customer = new ApiClient(port).login("customer@example.test", PASSWORD)) {
            HttpResponse<String> old = customer.post(PATH, body, "Idempotency-Key", "key-old");
            HttpResponse<String> recent = customer.post(PATH, body, "Idempotency-Key", "key-recent");
            assertThat(old.statusCode()).isEqualTo(201);
            assertThat(recent.statusCode()).isEqualTo(201);
            jdbcClient.sql("""
                            UPDATE idempotency_records SET expires_at = clock_timestamp() - interval '1 second'
                             WHERE idempotency_key = 'key-old'
                            """).update();

            HttpResponse<String> replayed = customer.post(PATH, body, "Idempotency-Key", "key-old");
            assertThat(replayed.statusCode()).isEqualTo(201);
            assertThat(replayed.headers().firstValue("Idempotent-Replayed")).hasValue("true");
            assertThat(replayed.body()).isEqualTo(old.body());
            assertThat(count("reservations")).isEqualTo(2);

            assertThat(runCleanup()).isEqualTo(1);

            assertThat(keys()).containsExactly("key-recent");
            HttpResponse<String> recentAgain = customer.post(PATH, body, "Idempotency-Key", "key-recent");
            assertThat(recentAgain.headers().firstValue("Idempotent-Replayed")).hasValue("true");
            HttpResponse<String> oldAgain = customer.post(PATH, body, "Idempotency-Key", "key-old");
            assertThat(oldAgain.statusCode()).isEqualTo(201);
            assertThat(oldAgain.headers().firstValue("Idempotent-Replayed")).isEmpty();
            assertThat(count("reservations")).isEqualTo(3);
        }
    }

    /**
     * 2,500 expired records go in batches of 1000, 1000 and 500, each batch with a new correlation ID in its log
     * line; records that expire in a second, or later, stay. The worker thread's MDC is empty afterwards.
     */
    @Test
    void deletesInBatchesOfAThousandEachWithItsOwnCorrelationId(CapturedOutput output) {
        UUID principal = testData.createUser();
        insertRecords(principal, "expired", 2_500, "clock_timestamp() - interval '1 minute'");
        insertRecords(principal, "soon", 3, "clock_timestamp() + interval '1 minute'");
        insertRecords(principal, "fresh", 2, "clock_timestamp() + interval '24 hours'");
        int logLinesBefore = batchLogLines(output).size();

        String mdcAfterwards = WorkerThread.call(workerTaskScheduler, () -> {
            assertThat(cleanup.runOnce()).isEqualTo(2_500);
            return MDC.get(CorrelationId.MDC_KEY);
        });

        assertThat(mdcAfterwards).isNull();
        assertThat(count("idempotency_records")).isEqualTo(5);
        assertThat(keys()).allSatisfy(key -> assertThat(key).doesNotStartWith("expired"));
        List<String[]> batches = batchLogLines(output).subList(logLinesBefore, batchLogLines(output).size());
        assertThat(batches).extracting(batch -> batch[1]).containsExactly("1000", "1000", "500");
        assertThat(batches).extracting(batch -> batch[0]).doesNotHaveDuplicates();

        assertThat(runCleanup()).isZero();
        assertThat(count("idempotency_records")).isEqualTo(5);
    }

    /** A record another transaction holds is skipped, not waited for; the next run deletes it. */
    @Test
    void skipsRecordsThatAnotherTransactionHolds() throws Exception {
        UUID principal = testData.createUser();
        insertRecords(principal, "expired", 5, "clock_timestamp() - interval '1 minute'");
        int deletedWhileLocked;
        try (Connection lockHolder = dataSource.getConnection()) {
            lockHolder.setAutoCommit(false);
            try (PreparedStatement lock = lockHolder.prepareStatement(
                    "SELECT 1 FROM idempotency_records WHERE idempotency_key = 'expired-1' FOR UPDATE")) {
                lock.execute();
            }
            long start = System.nanoTime();
            deletedWhileLocked = runCleanup();
            long elapsedMillis = (System.nanoTime() - start) / 1_000_000;
            // Far below the worker pool's 5 s lock_timeout: the locked row was skipped, not waited for.
            assertThat(elapsedMillis).isLessThan(4_000);
            lockHolder.rollback();
        }

        assertThat(deletedWhileLocked).isEqualTo(4);
        assertThat(keys()).containsExactly("expired-1");
        assertThat(runCleanup()).isEqualTo(1);
        assertThat(count("idempotency_records")).isZero();
    }

    private int runCleanup() {
        return WorkerThread.call(workerTaskScheduler, cleanup::runOnce);
    }

    /** Completed records (the deferred trigger requires a response) with keys {@code prefix-1} … {@code prefix-n}. */
    private void insertRecords(UUID principal, String prefix, int count, String expiresAt) {
        jdbcClient.sql("""
                        INSERT INTO idempotency_records (id, scope, principal_id, idempotency_key, request_hash,
                                                         response_status, response_body, expires_at)
                        SELECT gen_random_uuid(), 'CREATE_RESERVATION', :principal, :prefix || '-' || n,
                               repeat('a', 64), 201, '{}'::jsonb, %s
                          FROM generate_series(1, :count) AS n
                        """.formatted(expiresAt))
                .param("principal", principal)
                .param("prefix", prefix)
                .param("count", count)
                .update();
    }

    private List<String> keys() {
        return jdbcClient.sql("SELECT idempotency_key FROM idempotency_records ORDER BY idempotency_key")
                .query(String.class).list();
    }

    private long count(String table) {
        return jdbcClient.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }

    /** The batch log lines so far, as {correlation ID, deleted count}. */
    private static List<String[]> batchLogLines(CapturedOutput output) {
        List<String[]> lines = new ArrayList<>();
        Matcher matcher = BATCH_LOG.matcher(output.getAll());
        while (matcher.find()) {
            lines.add(new String[] {matcher.group(1), matcher.group(2)});
        }
        return lines;
    }
}
