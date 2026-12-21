package com.flashforge.shared.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationContext;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import com.flashforge.support.PostgresIntegrationTest;
import com.zaxxer.hikari.HikariDataSource;

/** BE-006: the three pools and the worker scheduler as ADR-011 §4 and ADR-010 §4 define them. */
class ConnectionPoolsIT extends PostgresIntegrationTest {

    @Autowired
    @Qualifier("httpDataSource")
    private HikariDataSource httpPool;

    @Autowired
    @Qualifier("workerDataSource")
    private HikariDataSource workerPool;

    @Autowired
    @Qualifier("simulatorDataSource")
    private HikariDataSource simulatorPool;

    @Autowired
    @Qualifier("workerTaskScheduler")
    private ThreadPoolTaskScheduler workerTaskScheduler;

    @Autowired
    private ApplicationContext context;

    @Test
    void httpPoolHasItsSizeAndSessionTimeouts() throws Exception {
        assertThat(httpPool.getMaximumPoolSize()).isEqualTo(20);
        assertThat(session(httpPool)).containsExactly(
                Map.entry("lock_timeout", "2s"), Map.entry("statement_timeout", "5s"),
                Map.entry("idle_in_transaction_session_timeout", "30s"), Map.entry("search_path", "flashforge"));
    }

    @Test
    void workerPoolHasItsSizeTimeoutAndSessionTimeouts() throws Exception {
        assertThat(workerPool.getMaximumPoolSize()).isEqualTo(4);
        assertThat(workerPool.getConnectionTimeout()).isEqualTo(5_000);
        assertThat(session(workerPool)).containsExactly(
                Map.entry("lock_timeout", "5s"), Map.entry("statement_timeout", "15s"),
                Map.entry("idle_in_transaction_session_timeout", "30s"), Map.entry("search_path", "flashforge"));
    }

    @Test
    void simulatorPoolHasItsSizeTimeoutAndSessionTimeouts() throws Exception {
        assertThat(simulatorPool.getMaximumPoolSize()).isEqualTo(2);
        assertThat(simulatorPool.getConnectionTimeout()).isEqualTo(2_000);
        assertThat(session(simulatorPool)).containsExactly(
                Map.entry("lock_timeout", "0"), Map.entry("statement_timeout", "2s"),
                Map.entry("idle_in_transaction_session_timeout", "30s"),
                Map.entry("search_path", "payment_simulator"));
    }

    @Test
    void workerSchedulerHasFourThreadsAndLeavesTheApplicationExecutorInPlace() {
        assertThat(workerTaskScheduler.getScheduledThreadPoolExecutor().getCorePoolSize()).isEqualTo(4);
        assertThat(context.containsBean("applicationTaskExecutor")).isTrue();
    }

    private static Map<String, String> session(HikariDataSource pool) throws Exception {
        Map<String, String> settings = new LinkedHashMap<>();
        try (Connection connection = pool.getConnection(); Statement statement = connection.createStatement()) {
            for (String name : new String[] {"lock_timeout", "statement_timeout",
                    "idle_in_transaction_session_timeout", "search_path"}) {
                try (ResultSet result = statement.executeQuery("SHOW " + name)) {
                    result.next();
                    settings.put(name, result.getString(1));
                }
            }
        }
        return settings;
    }
}
