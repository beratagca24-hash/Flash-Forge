package com.flashforge.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.flashforge.paymentsimulator.PaymentSimulator.Scenario;
import com.flashforge.support.InvariantAssertions.StockSnapshot;

/**
 * L-01 for the rows of {@code Architecture.md} §6.0 that PAY-003 and PAY-004 add, against a real PostgreSQL: T4, T5
 * and T7 under reconciliation's lease, R1 and T6'. From every state that is not a source of the gate — another
 * status, an {@code UNKNOWN} attempt without a lease or with another token, and for T6' an attempt that was never
 * dispatched — the transition changes no row (the attempt row, {@code updated_at} included, stays as it was) and
 * writes nothing else: no order, reservation, stock or outbox change. The happy paths are in
 * {@link ReconciliationIT} and {@link StalePendingRecoveryIT}.
 */
class ReconciliationTransitionsIT extends ReconciliationTestSupport {

    private static final String TOKEN = "test-instance:lease-token";

    /**
     * Leased T4, T5, T7 and R1 × every state outside {@code UNKNOWN} + this token: no change, nothing written.
     */
    @ParameterizedTest(name = "{0} from {1}")
    @CsvSource({
            "T4, PENDING", "T4, UNKNOWN_NO_LEASE", "T4, UNKNOWN_OTHER_TOKEN", "T4, SUCCEEDED", "T4, FAILED",
            "T4, VOIDED",
            "T5, PENDING", "T5, UNKNOWN_NO_LEASE", "T5, UNKNOWN_OTHER_TOKEN", "T5, SUCCEEDED", "T5, FAILED",
            "T5, VOIDED",
            "T7, PENDING", "T7, UNKNOWN_NO_LEASE", "T7, UNKNOWN_OTHER_TOKEN", "T7, SUCCEEDED", "T7, FAILED",
            "T7, VOIDED",
            "R1, PENDING", "R1, UNKNOWN_NO_LEASE", "R1, UNKNOWN_OTHER_TOKEN", "R1, SUCCEEDED", "R1, FAILED",
            "R1, VOIDED"})
    void aLeasedTransitionOutsideItsGateChangesNothing(String transition, String state) {
        PendingOrder order = pendingOrder(2);
        moveTo(order, state);
        Map<String, Object> before = rowOf(order);
        long eventsBefore = count("outbox_events");
        StockSnapshot stockBefore = stock(order.productId());

        boolean applied = inTransaction(() -> switch (transition) {
            case "T4" -> transitions.succeed(order.attemptId(), TOKEN);
            case "T5" -> transitions.fail(order.attemptId(), "CARD_DECLINED", TOKEN);
            case "T7" -> transitions.markVoided(order.attemptId(), TOKEN);
            case "R1" -> attemptRepository.reschedule(order.attemptId(), TOKEN, Duration.ofSeconds(60),
                    Duration.ofMinutes(5), "no answer").isPresent();
            default -> throw new IllegalArgumentException(transition);
        });

        assertThat(applied).isFalse();
        assertThat(rowOf(order)).isEqualTo(before);
        assertThat(orderStatus(order.orderId())).isEqualTo("PENDING_PAYMENT");
        assertThat(reservationStatus(order.reservationId())).isEqualTo("PAYMENT_PENDING");
        assertThat(stock(order.productId())).isEqualTo(stockBefore);
        assertThat(count("outbox_events")).isEqualTo(eventsBefore);
    }

    /** T6' × every non-source state: {@code UNKNOWN}, terminal, and {@code PENDING} never dispatched (A0). */
    @ParameterizedTest
    @CsvSource({"UNKNOWN_NO_LEASE", "SUCCEEDED", "FAILED", "VOIDED", "PENDING_NOT_DISPATCHED"})
    void t6PrimeOutsideItsGateChangesNothing(String state) {
        PendingOrder order = pendingOrder(2);
        moveTo(order, state);
        Map<String, Object> before = rowOf(order);
        long eventsBefore = count("outbox_events");

        assertThat(inTransaction(() -> transitions.markUnknownAfterStalePending(order.attemptId()))).isFalse();

        assertThat(rowOf(order)).isEqualTo(before);
        assertThat(count("outbox_events")).isEqualTo(eventsBefore);
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(10, 2));
    }

    /** Under the lease with this token, the same transitions apply and clear all three lease columns. */
    @ParameterizedTest
    @CsvSource({"T4, SUCCEEDED", "T5, FAILED", "T7, VOIDED"})
    void aLeasedTransitionWithItsTokenAppliesAndClearsTheLease(String transition, String status) {
        PendingOrder order = pendingOrder(2);
        moveTo(order, "UNKNOWN_THIS_TOKEN");
        switch (status) {
            case "SUCCEEDED" -> providerDecides(order, Scenario.SUCCEED);
            case "FAILED" -> providerDecides(order, Scenario.FAIL);
            default -> providerVoided(order);
        }

        boolean applied = inTransaction(() -> switch (transition) {
            case "T4" -> transitions.succeed(order.attemptId(), TOKEN);
            case "T5" -> transitions.fail(order.attemptId(), "CARD_DECLINED", TOKEN);
            default -> transitions.markVoided(order.attemptId(), TOKEN);
        });

        assertThat(applied).isTrue();
        assertThat(rowOf(order)).containsEntry("status", status).containsEntry("locked_by", null)
                .containsEntry("locked_at", null).containsEntry("locked_until", null);
        invariantAssertions.assertAllStateInvariants();
    }

    /** The leased transitions only join a transaction, like the handler's. */
    @Test
    void theLeasedTransitionsRefuseToRunWithoutATransaction() {
        PendingOrder order = pendingOrder(1);
        moveTo(order, "UNKNOWN_THIS_TOKEN");

        assertThatThrownBy(() -> transitions.succeed(order.attemptId(), TOKEN))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> transitions.markUnknownAfterStalePending(order.attemptId()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(attemptStatus(order.attemptId())).isEqualTo("UNKNOWN");
    }

    /** Puts the attempt in {@code state} with the columns that state requires (DatabaseDesign.md §3.9). */
    private void moveTo(PendingOrder order, String state) {
        String status = switch (state) {
            case "PENDING_NOT_DISPATCHED" -> "PENDING";
            case "UNKNOWN_NO_LEASE", "UNKNOWN_OTHER_TOKEN", "UNKNOWN_THIS_TOKEN" -> "UNKNOWN";
            default -> state;
        };
        String token = switch (state) {
            case "UNKNOWN_OTHER_TOKEN" -> "other-instance:other-token";
            case "UNKNOWN_THIS_TOKEN" -> TOKEN;
            default -> null;
        };
        boolean dispatched = !state.equals("PENDING_NOT_DISPATCHED");
        jdbcClient.sql("""
                        UPDATE payment_attempts
                           SET status = :status,
                               authorization_started_at = CASE WHEN :dispatched
                                                               THEN clock_timestamp() - interval '10 minutes' END,
                               authorize_request_count = CASE WHEN :dispatched THEN 1 ELSE 0 END,
                               failure_code = CASE WHEN :status = 'FAILED' THEN 'CARD_DECLINED' END,
                               next_reconcile_at = CASE WHEN :status = 'UNKNOWN' THEN clock_timestamp() END,
                               reconcile_deadline_at = CASE WHEN :status = 'UNKNOWN'
                                                            THEN clock_timestamp() + interval '15 minutes' END,
                               locked_by = CAST(:token AS varchar),
                               locked_at = CASE WHEN CAST(:token AS varchar) IS NOT NULL THEN clock_timestamp() END,
                               locked_until = CASE WHEN CAST(:token AS varchar) IS NOT NULL
                                                   THEN clock_timestamp() + interval '30 seconds' END
                         WHERE id = :id
                        """).param("id", order.attemptId()).param("status", status).param("token", token)
                .param("dispatched", dispatched).update();
        if (status.equals("UNKNOWN")) {
            jdbcClient.sql("""
                            INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, schema_version,
                                                       payload, status, attempt_count, processed_at)
                            SELECT gen_random_uuid(), 'PAYMENT', id, 'PaymentOutcomeUnknown', 1,
                                   jsonb_build_object('orderId', order_id::text, 'paymentAttemptId', id::text,
                                                      'reason', 'AUTHORIZE_TIMEOUT', 'reconcileDeadlineAt',
                                                      reconcile_deadline_at::text),
                                   'PROCESSED', 1, clock_timestamp()
                              FROM payment_attempts WHERE id = :id
                            """).param("id", order.attemptId()).update();
            jdbcClient.sql("UPDATE outbox_events SET status = 'PROCESSED', processed_at = clock_timestamp()"
                    + " WHERE id = :id").param("id", order.eventId()).update();
        }
    }

    private Map<String, Object> rowOf(PendingOrder order) {
        return jdbcClient.sql("SELECT * FROM payment_attempts WHERE id = :id").param("id", order.attemptId())
                .query().singleRow();
    }

    private long count(String table) {
        return jdbcClient.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }

    private <T> T inTransaction(Supplier<T> work) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return template.execute(status -> work.get());
    }
}
