package com.flashforge.shared.transaction;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.flashforge.inventory.application.InventoryService;
import com.flashforge.support.PostgresIntegrationTest;
import com.zaxxer.hikari.HikariDataSource;

/**
 * D-06: with every HTTP connection taken, a request fails after the production pool timeout (3 s) with
 * {@code 503} and is not retried. The test profile's longer timeout is set back to the production value.
 */
@TestPropertySource(properties = "flashforge.datasource.http.connection-timeout=3000")
class HttpPoolExhaustionIT extends PostgresIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    @Qualifier("httpDataSource")
    private HikariDataSource httpPool;

    @Autowired
    private Endpoint endpoint;

    @Test
    void d06AnExhaustedHttpPoolIsReported503AfterTheConnectionTimeoutWithoutRetry() throws Exception {
        UUID productId = testData.createProductWithStock(10);
        List<Connection> taken = new ArrayList<>();
        HttpResponse<String> response;
        long elapsedMillis;
        try {
            for (int i = 0; i < httpPool.getMaximumPoolSize(); i++) {
                taken.add(httpPool.getConnection());
            }
            long start = System.nanoTime();
            response = get("/test/db/reserve/" + productId);
            elapsedMillis = Duration.ofNanos(System.nanoTime() - start).toMillis();
        } finally {
            for (Connection connection : taken) {
                connection.close();
            }
        }

        DatabasePolicyIT.assertServiceBusy(response);
        assertThat(endpoint.attempts).hasValue(1);
        assertThat(elapsedMillis).isBetween(2_500L, 6_000L);
        assertThat(jdbcClient.sql("SELECT reserved_quantity FROM inventory WHERE product_id = :id")
                .param("id", productId).query(Long.class).single()).isZero();
    }

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(30))
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Config {

        @Bean
        Endpoint endpoint(TransientDbRetryExecutor retryExecutor, InventoryService inventoryService) {
            return new Endpoint(retryExecutor, inventoryService);
        }
    }

    @RestController
    static class Endpoint {

        final AtomicInteger attempts = new AtomicInteger();
        private final TransientDbRetryExecutor retryExecutor;
        private final InventoryService inventoryService;

        Endpoint(TransientDbRetryExecutor retryExecutor, InventoryService inventoryService) {
            this.retryExecutor = retryExecutor;
            this.inventoryService = inventoryService;
        }

        @GetMapping("/test/db/reserve/{productId}")
        void reserve(@PathVariable UUID productId) {
            retryExecutor.run(() -> {
                attempts.incrementAndGet();
                inventoryService.reserve(productId, 1);
            });
        }
    }
}
