package com.flashforge.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Real PostgreSQL for integration tests (TEST-002). Same image as compose.yaml so tests run against
 * the production major version; H2 or any other substitute is not used (ProjectRules §4).
 *
 * <p>The container is a bean of the cached test application context, so all integration test classes
 * sharing that context reuse one container. {@link ServiceConnection} wires the datasource to it.
 */
@TestConfiguration(proxyBeanMethods = false)
public class PostgresContainerConfiguration {

    public static final String POSTGRES_IMAGE = "postgres:18.7";

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgresContainer() {
        return new PostgreSQLContainer(DockerImageName.parse(POSTGRES_IMAGE));
    }
}
