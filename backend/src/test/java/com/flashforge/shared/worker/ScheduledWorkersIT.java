package com.flashforge.shared.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

import com.flashforge.support.PostgresIntegrationTest;

/**
 * The production wiring of the schedules (RES-004, OPS-006, OUT-002, PAY-003, PAY-004): with the workers enabled, as
 * outside the test profile, the application starts its {@link PeriodicWorker}s on the worker scheduler (the
 * reconciliation and stale {@code PENDING} recovery schedules included), and they act on their own
 * — an expired reservation is expired, an expired idempotency record deleted, and the outbox events of both the
 * reservation and its expiry are dispatched (no handler → {@code PROCESSED}), with nobody calling a round.
 * Short intervals keep the test fast; the outcome is awaited, not slept for. The context is closed afterwards, so
 * its schedules stop instead of polling for the rest of the test run.
 */
@DirtiesContext
@TestPropertySource(properties = {
        "flashforge.reservation.expiry.enabled=true",
        "flashforge.reservation.expiry.interval=100ms",
        "flashforge.idempotency.cleanup.enabled=true",
        "flashforge.idempotency.cleanup.interval=100ms",
        "flashforge.outbox.dispatcher.enabled=true",
        "flashforge.outbox.dispatcher.interval=100ms",
        "flashforge.payment.reconciliation.enabled=true",
        "flashforge.payment.reconciliation.interval=100ms",
        "flashforge.payment.stale-pending-recovery.enabled=true",
        "flashforge.payment.stale-pending-recovery.interval=100ms",
        "flashforge.metrics.gauge-refresh.enabled=true",
        "flashforge.metrics.gauge-refresh.interval=100ms"})
class ScheduledWorkersIT extends PostgresIntegrationTest {

    @Autowired
    private PeriodicWorker reservationExpirySchedule;

    @Autowired
    private PeriodicWorker idempotencyCleanupSchedule;

    @Autowired
    private PeriodicWorker outboxDispatcherSchedule;

    @Autowired
    private PeriodicWorker paymentReconciliationSchedule;

    @Autowired
    private PeriodicWorker stalePendingRecoverySchedule;

    @Autowired
    private PeriodicWorker gaugeRefreshSchedule;

    @Test
    void theWorkersRunOnTheirScheduleWhenEnabled() {
        assertThat(reservationExpirySchedule.isRunning()).isTrue();
        assertThat(idempotencyCleanupSchedule.isRunning()).isTrue();
        assertThat(outboxDispatcherSchedule.isRunning()).isTrue();
        assertThat(paymentReconciliationSchedule.isRunning()).isTrue();
        assertThat(stalePendingRecoverySchedule.isRunning()).isTrue();
        assertThat(gaugeRefreshSchedule.isRunning()).isTrue();
        UUID customerId = testData.createUser();
        UUID productId = testData.createProductWithStock(5, 2);
        UUID campaignId = testData.createActiveCampaign(productId, new BigDecimal("99.90"));
        UUID reservationId = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO reservations (id, customer_id, campaign_id, status, expires_at)
                        VALUES (:id, :customerId, :campaignId, 'ACTIVE', clock_timestamp() - interval '1 second')
                        """)
                .param("id", reservationId).param("customerId", customerId).param("campaignId", campaignId).update();
        jdbcClient.sql("""
                        INSERT INTO reservation_items (id, reservation_id, product_id, quantity, unit_price, currency)
                        VALUES (gen_random_uuid(), :id, :productId, 2, 99.90, 'TRY')
                        """)
                .param("id", reservationId).param("productId", productId).update();
        testData.holdQuota(campaignId, productId, customerId, 2);
        jdbcClient.sql("""
                        INSERT INTO idempotency_records (id, scope, principal_id, idempotency_key, request_hash,
                                                         response_status, response_body, expires_at)
                        VALUES (gen_random_uuid(), 'CREATE_RESERVATION', :customerId, 'expired-key', repeat('a', 64),
                                201, '{}'::jsonb, clock_timestamp() - interval '1 second')
                        """)
                .param("customerId", customerId).update();

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(jdbcClient.sql("SELECT status FROM reservations WHERE id = :id").param("id", reservationId)
                    .query(String.class).single()).isEqualTo("EXPIRED");
            assertThat(jdbcClient.sql("SELECT count(*) FROM idempotency_records").query(Long.class).single())
                    .isZero();
        });
        assertThat(invariantAssertions.stockOf(productId).reserved()).isZero();
        assertThat(invariantAssertions.quotaHeld(campaignId, productId, customerId)).isZero();
        assertThat(jdbcClient.sql("""
                        SELECT count(*) FROM outbox_events
                         WHERE aggregate_id = :id AND event_type = 'ReservationExpired' AND correlation_id IS NOT NULL
                        """).param("id", reservationId).query(Long.class).single()).isEqualTo(1);
        jdbcClient.sql("""
                        INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, schema_version, payload,
                                                   status)
                        VALUES (gen_random_uuid(), 'RESERVATION', :id, 'ReservationCreated', 1, '{}'::jsonb, 'PENDING')
                        """).param("id", reservationId).update();
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(jdbcClient.sql(
                        "SELECT count(*) FROM outbox_events WHERE aggregate_id = :id AND status = 'PROCESSED'")
                .param("id", reservationId).query(Long.class).single()).isEqualTo(2));
    }
}
