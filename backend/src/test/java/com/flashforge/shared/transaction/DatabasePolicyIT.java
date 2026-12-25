package com.flashforge.shared.transaction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.flashforge.inventory.application.InventoryService;
import com.flashforge.support.PostgresIntegrationTest;
import com.flashforge.support.Repetitions;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

/** BE-006: transaction rules, retry and the 503 mapping against a real PostgreSQL (D-01 – D-07, D-11). */
class DatabasePolicyIT extends PostgresIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private Probe probe;

    @Autowired
    private Endpoints endpoints;

    @Autowired
    private TransientDbRetryExecutor retryExecutor;

    @Autowired
    @Qualifier("workerTaskScheduler")
    private ThreadPoolTaskScheduler workerTaskScheduler;

    @Autowired
    private MeterRegistry meterRegistry;

    @BeforeEach
    void resetAttempts() {
        probe.resetAttempts();
        endpoints.attempts.set(0);
    }

    @Test
    void d01CommandTransactionsRunReadCommitted() {
        assertThat(probe.isolation()).isEqualTo("read committed");
    }

    @RepeatedTest(Repetitions.CHAOS)
    void d02ACheckedExceptionRollsTheCommandBack() {
        UUID productId = testData.createProductWithStock(10);

        assertThatThrownBy(() -> probe.reserveThenThrowChecked(productId)).hasMessage("checked failure");

        assertThat(reserved(productId)).isZero();
    }

    @Test
    void d04ALockHeldBeyondLockTimeoutIsRetriedThreeTimesThenReported503() throws Exception {
        UUID productId = testData.createProductWithStock(10);
        double retriesBefore = retries("55P03");
        double busyBefore = serviceBusy();

        HttpResponse<String> response;
        try (Connection lockHolder = dataSource.getConnection()) {
            lockHolder.setAutoCommit(false);
            try (PreparedStatement lock = lockHolder.prepareStatement(
                    "SELECT 1 FROM inventory WHERE product_id = ? FOR UPDATE")) {
                lock.setObject(1, productId);
                lock.execute();
            }
            response = get("/test/db/reserve/" + productId);
            lockHolder.rollback();
        }

        assertServiceBusy(response);
        assertThat(endpoints.attempts).hasValue(3);
        assertThat(retries("55P03") - retriesBefore).isEqualTo(2);
        assertThat(serviceBusy() - busyBefore).isEqualTo(1);
        assertThat(reserved(productId)).isZero();
    }

    @Test
    void d05ADeadlockVictimIsRetriedAndEachEffectIsAppliedOnce() throws Exception {
        UUID first = testData.createProductWithStock(10);
        UUID second = testData.createProductWithStock(10);
        CountDownLatch bothHoldTheirFirstLock = new CountDownLatch(2);
        double retriesBefore = retries("40P01");

        try (ExecutorService threads = Executors.newFixedThreadPool(2)) {
            Future<?> forward = threads.submit(() -> retryExecutor.run(
                    () -> probe.reserveInOrder(first, second, bothHoldTheirFirstLock)));
            Future<?> backward = threads.submit(() -> retryExecutor.run(
                    () -> probe.reserveInOrder(second, first, bothHoldTheirFirstLock)));
            forward.get(30, TimeUnit.SECONDS);
            backward.get(30, TimeUnit.SECONDS);
        }

        assertThat(probe.attempts()).isEqualTo(3);
        assertThat(retries("40P01") - retriesBefore).isEqualTo(1);
        assertThat(reserved(first)).isEqualTo(2);
        assertThat(reserved(second)).isEqualTo(2);
    }

    @Test
    void d07AStatementTimeoutIsReported503WithoutRetry() throws Exception {
        double busyBefore = serviceBusy();

        HttpResponse<String> response = get("/test/db/sleep");

        assertServiceBusy(response);
        assertThat(endpoints.attempts).hasValue(1);
        assertThat(serviceBusy() - busyBefore).isEqualTo(1);
    }

    @Test
    void d11AWorkerTransactionRunsOnOneWorkerConnectionAndRollsBackEntirely() throws Exception {
        UUID first = testData.createProductWithStock(10);
        UUID second = testData.createProductWithStock(10);
        List<Session> sessions = new CopyOnWriteArrayList<>();

        Future<?> work = workerTaskScheduler.submit(() -> probe.reserveBothThenFail(first, second, sessions));

        assertThatThrownBy(work::get).isInstanceOf(ExecutionException.class)
                .cause().hasMessage("forced failure after both writes");
        assertThat(sessions).hasSize(2);
        assertThat(sessions).extracting(Session::backendPid).containsOnly(sessions.getFirst().backendPid());
        assertThat(sessions).extracting(Session::statementTimeout).containsOnly("15s");
        assertThat(reserved(first)).isZero();
        assertThat(reserved(second)).isZero();
    }

    @Test
    void transactionsOutsideWorkerThreadsUseTheHttpPool() {
        UUID first = testData.createProductWithStock(10);
        UUID second = testData.createProductWithStock(10);
        List<Session> sessions = new CopyOnWriteArrayList<>();

        assertThatThrownBy(() -> probe.reserveBothThenFail(first, second, sessions));

        assertThat(sessions).extracting(Session::statementTimeout).containsOnly("5s");
    }

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(30))
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    static void assertServiceBusy(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.headers().firstValue("Retry-After")).hasValue("1");
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(response.body()).contains("\"code\":\"SERVICE_BUSY\"", "\"correlationId\":");
    }

    private long reserved(UUID productId) {
        return jdbcClient.sql("SELECT reserved_quantity FROM inventory WHERE product_id = :id")
                .param("id", productId)
                .query(Long.class)
                .single();
    }

    /** {@code flashforge_http_service_busy_total} (OPS-002). */
    private double serviceBusy() {
        return meterRegistry.get("flashforge.http.service.busy").counter().count();
    }

    private double retries(String sqlState) {
        Counter counter = meterRegistry.find("flashforge.db.transient.retry").tag("sqlstate", sqlState).counter();
        return counter != null ? counter.count() : 0;
    }

    record Session(int backendPid, String statementTimeout) {
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Config {

        @Bean
        Probe probe(JdbcClient jdbcClient, InventoryService inventoryService) {
            return new Probe(jdbcClient, inventoryService);
        }

        @Bean
        Endpoints endpoints(TransientDbRetryExecutor retryExecutor, InventoryService inventoryService,
                Probe probe) {
            return new Endpoints(retryExecutor, inventoryService, probe);
        }
    }

    /** Command transactions built from the real inventory use case. */
    static class Probe {

        private final AtomicInteger attempts = new AtomicInteger();
        private final JdbcClient jdbcClient;
        private final InventoryService inventoryService;

        Probe(JdbcClient jdbcClient, InventoryService inventoryService) {
            this.jdbcClient = jdbcClient;
            this.inventoryService = inventoryService;
        }

        public int attempts() {
            return attempts.get();
        }

        public void resetAttempts() {
            attempts.set(0);
        }

        @CommandTransaction
        public String isolation() {
            return jdbcClient.sql("SHOW transaction_isolation").query(String.class).single();
        }

        @CommandTransaction
        public void reserveThenThrowChecked(UUID productId) throws Exception {
            inventoryService.reserve(productId, 1);
            throw new Exception("checked failure");
        }

        /** Takes the first row lock, waits until the other transaction holds its first lock, then the second. */
        @CommandTransaction
        public void reserveInOrder(UUID first, UUID second, CountDownLatch bothHoldTheirFirstLock) {
            attempts.incrementAndGet();
            inventoryService.reserve(first, 1);
            bothHoldTheirFirstLock.countDown();
            try {
                assertThat(bothHoldTheirFirstLock.await(10, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
            inventoryService.reserve(second, 1);
        }

        @CommandTransaction
        public void reserveBothThenFail(UUID first, UUID second, List<Session> sessions) {
            inventoryService.reserve(first, 1);
            sessions.add(currentSession());
            inventoryService.reserve(second, 1);
            sessions.add(currentSession());
            throw new IllegalStateException("forced failure after both writes");
        }

        @CommandTransaction
        public void sleepLongerThanTheStatementTimeout() {
            jdbcClient.sql("SELECT pg_sleep(10)").query(Object.class).optional();
        }

        private Session currentSession() {
            return jdbcClient.sql("SELECT pg_backend_pid(), current_setting('statement_timeout')")
                    .query((rs, row) -> new Session(rs.getInt(1), rs.getString(2)))
                    .single();
        }
    }

    @RestController
    static class Endpoints {

        final AtomicInteger attempts = new AtomicInteger();
        private final TransientDbRetryExecutor retryExecutor;
        private final InventoryService inventoryService;
        private final Probe probe;

        Endpoints(TransientDbRetryExecutor retryExecutor, InventoryService inventoryService, Probe probe) {
            this.retryExecutor = retryExecutor;
            this.inventoryService = inventoryService;
            this.probe = probe;
        }

        @GetMapping("/test/db/reserve/{productId}")
        void reserve(@PathVariable UUID productId) {
            retryExecutor.run(() -> {
                attempts.incrementAndGet();
                inventoryService.reserve(productId, 1);
            });
        }

        @GetMapping("/test/db/sleep")
        void sleep() {
            retryExecutor.run(() -> {
                attempts.incrementAndGet();
                probe.sleepLongerThanTheStatementTimeout();
            });
        }
    }
}
