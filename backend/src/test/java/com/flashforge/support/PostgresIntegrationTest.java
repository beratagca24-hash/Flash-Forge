package com.flashforge.support;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

/**
 * Base class for integration tests against PostgreSQL in Testcontainers.
 *
 * <p>Deliberately <b>not</b> {@code @Transactional}: a test-managed transaction would wrap the code under
 * test, hide its real commit/rollback behaviour and make concurrent threads invisible to each other.
 * Each test instead starts from empty tables, so tests do not depend on execution order.
 *
 * <p>All subclasses share one Spring context (same configuration), hence one container and one pool.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({PostgresContainerConfiguration.class, TestData.class, InvariantAssertions.class})
@ActiveProfiles("test")
public abstract class PostgresIntegrationTest {

    @Autowired
    protected JdbcClient jdbcClient;

    @Autowired
    protected TestData testData;

    @Autowired
    protected InvariantAssertions invariantAssertions;

    @BeforeEach
    void cleanDatabase() {
        jdbcClient.sql("TRUNCATE TABLE payment_attempts, order_items, orders, reservation_items, reservations,"
                + " customer_campaign_quotas, campaign_products,"
                + " inventory, campaigns, products, users, spring_session_attributes, spring_session, idempotency_records,"
                + " outbox_events, audit_logs,"
                + " payment_simulator.simulated_payments, payment_simulator.scenario_overrides").update();
    }
}
