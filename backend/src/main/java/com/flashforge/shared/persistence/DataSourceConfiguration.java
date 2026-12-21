package com.flashforge.shared.persistence;

import javax.sql.DataSource;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import com.zaxxer.hikari.HikariDataSource;

/**
 * The three connection pools of ADR-011 §4, configured under {@code flashforge.datasource.*}.
 *
 * <p>The pools are not injected by type. Application code, {@code JdbcClient}, the transaction manager and
 * Flyway all use the primary {@link PoolRoutingDataSource}, which picks the HTTP or the worker pool for the
 * current thread. The simulator pool is reserved for the {@code paymentsimulator} module (PAY-001).
 */
@Configuration(proxyBeanMethods = false)
class DataSourceConfiguration {

    @Bean(defaultCandidate = false)
    @ConfigurationProperties("flashforge.datasource.http")
    HikariDataSource httpDataSource(DataSourceProperties properties, ObjectProvider<JdbcConnectionDetails> details) {
        return newPool(properties, details);
    }

    @Bean(defaultCandidate = false)
    @ConfigurationProperties("flashforge.datasource.worker")
    HikariDataSource workerDataSource(DataSourceProperties properties, ObjectProvider<JdbcConnectionDetails> details) {
        return newPool(properties, details);
    }

    @Bean(defaultCandidate = false)
    @ConfigurationProperties("flashforge.datasource.simulator")
    HikariDataSource simulatorDataSource(DataSourceProperties properties,
            ObjectProvider<JdbcConnectionDetails> details) {
        return newPool(properties, details);
    }

    @Bean
    @Primary
    DataSource dataSource(@Qualifier("httpDataSource") DataSource http,
            @Qualifier("workerDataSource") DataSource worker) {
        return new PoolRoutingDataSource(http, worker);
    }

    /**
     * Connection details come from {@code spring.datasource.*}, unless another source provides them
     * (in integration tests: the Testcontainers database).
     */
    private static HikariDataSource newPool(DataSourceProperties properties,
            ObjectProvider<JdbcConnectionDetails> details) {
        HikariDataSource pool = new HikariDataSource();
        JdbcConnectionDetails connection = details.getIfAvailable();
        if (connection != null) {
            pool.setJdbcUrl(connection.getJdbcUrl());
            pool.setUsername(connection.getUsername());
            pool.setPassword(connection.getPassword());
        } else {
            pool.setJdbcUrl(properties.determineUrl());
            pool.setUsername(properties.determineUsername());
            pool.setPassword(properties.determinePassword());
        }
        return pool;
    }
}
