package com.flashforge.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.flashforge.support.InvariantAssertions.StockSnapshot;

/**
 * L-01 for the payment rows of {@code Architecture.md} §6.0 as the handler applies them (T4, T5, T6, T7, D0), against
 * a real PostgreSQL: from every status that is not a source of the handler's gate ({@code PENDING}, §6.3), the
 * transition changes no row and writes nothing else — no order, reservation, stock or outbox change — and D0
 * neither records a dispatch nor lets the event call the provider. Rule 3 of §6.0: once the attempt gate changed the
 * attempt, an order, reservation or stock row that does not follow is an invariant breach, and the whole transaction
 * rolls back, the attempt gate included. The happy paths are in {@link PaymentInitiationIT}.
 */
class PaymentTransitionsIT extends PaymentTestSupport {

    /**
     * Each handler transition × each non-source status: {@code false}, and the attempt, order, reservation, stock and
     * outbox are exactly as before (the attempt row's {@code updated_at} included, so no UPDATE touched it).
     */
    @ParameterizedTest(name = "{0} from {1}")
    @CsvSource({
            "T4, UNKNOWN", "T4, SUCCEEDED", "T4, FAILED", "T4, VOIDED",
            "T5, UNKNOWN", "T5, SUCCEEDED", "T5, FAILED", "T5, VOIDED",
            "T6, UNKNOWN", "T6, SUCCEEDED", "T6, FAILED", "T6, VOIDED",
            "T7, UNKNOWN", "T7, SUCCEEDED", "T7, FAILED", "T7, VOIDED",
            "D0, UNKNOWN", "D0, SUCCEEDED", "D0, FAILED", "D0, VOIDED"})
    void aTransitionFromANonSourceStatusChangesNothing(String transition, String status) {
        PendingOrder order = pendingOrder(2);
        moveAttempt(order, status);
        Map<String, Object> attemptBefore = rowOf(order);
        long eventsBefore = count("outbox_events");
        StockSnapshot stockBefore = stock(order.productId());

        boolean applied = inTransaction(() -> switch (transition) {
            case "T4" -> transitions.succeed(order.attemptId());
            case "T5" -> transitions.fail(order.attemptId(), "CARD_DECLINED");
            case "T6" -> transitions.markUnknownAfterTimeout(order.attemptId());
            case "T7" -> transitions.markVoided(order.attemptId());
            case "D0" -> transitions.recordDispatch(order.attemptId()).isPresent();
            default -> throw new IllegalArgumentException(transition);
        });

        assertThat(applied).isFalse();
        assertThat(rowOf(order)).isEqualTo(attemptBefore);
        assertThat(orderStatus(order.orderId())).isEqualTo("PENDING_PAYMENT");
        assertThat(reservationStatus(order.reservationId())).isEqualTo("PAYMENT_PENDING");
        assertThat(stock(order.productId())).isEqualTo(stockBefore);
        assertThat(count("outbox_events")).isEqualTo(eventsBefore);
    }

    /**
     * D0 through the dispatcher on an attempt that is no longer {@code PENDING} (§6.3: "attempt PENDING değilse
     * authorize çağrılmaz"): no request reaches the provider, the dispatch is not recorded, the event is
     * {@code PROCESSED} after one attempt.
     */
    @ParameterizedTest
    @CsvSource({"UNKNOWN", "SUCCEEDED", "FAILED", "VOIDED"})
    void theHandlerSendsNoAuthorizeForAnAttemptThatIsNoLongerPending(String status) {
        PendingOrder order = pendingOrder(1);
        moveAttempt(order, status);
        Map<String, Object> attemptBefore = rowOf(order);

        runRound(applicationDispatcher);

        assertThat(rowOf(order)).isEqualTo(attemptBefore);
        assertThat(event(order.eventId())).containsEntry("status", "PROCESSED").containsEntry("attempt_count", 1);
        assertThat(simulatedPayments()).isZero();
    }

    /** Rule 3: the order is not {@code PENDING_PAYMENT} although its attempt was → T4 and T5 roll back entirely. */
    @Test
    void anOrderThatDoesNotFollowTheAttemptRollsTheTransitionBack() {
        PendingOrder order = pendingOrder(2);
        jdbcClient.sql("UPDATE orders SET status = 'CONFIRMED' WHERE id = :id").param("id", order.orderId()).update();

        assertRolledBack(order, () -> transitions.succeed(order.attemptId()), "Order " + order.orderId());
        assertRolledBack(order, () -> transitions.fail(order.attemptId(), "X"), "Order " + order.orderId());
        assertRolledBack(order, () -> transitions.markVoided(order.attemptId()), "Order " + order.orderId());
    }

    /** Rule 3: the reservation is not {@code PAYMENT_PENDING} although its order and attempt were. */
    @Test
    void aReservationThatDoesNotFollowRollsTheTransitionBack() {
        PendingOrder order = pendingOrder(2);
        jdbcClient.sql("UPDATE reservations SET status = 'EXPIRED' WHERE id = :id").param("id", order.reservationId())
                .update();

        assertRolledBack(order, () -> transitions.succeed(order.attemptId()), "Reservation " + order.reservationId());
        assertRolledBack(order, () -> transitions.fail(order.attemptId(), "X"), "Reservation " + order.reservationId());
        assertThat(orderStatus(order.orderId())).isEqualTo("PENDING_PAYMENT");
    }

    /** Rule 3: the stock no longer covers the reservation → the sale (T4) and the release (T5) roll back. */
    @Test
    void stockThatDoesNotCoverTheReservationRollsTheTransitionBack() {
        PendingOrder order = pendingOrder(2);
        jdbcClient.sql("UPDATE inventory SET reserved_quantity = 1 WHERE product_id = :id")
                .param("id", order.productId()).update();

        assertRolledBack(order, () -> transitions.succeed(order.attemptId()), "product " + order.productId());
        assertRolledBack(order, () -> transitions.fail(order.attemptId(), "X"), "product " + order.productId());
        assertThat(orderStatus(order.orderId())).isEqualTo("PENDING_PAYMENT");
        assertThat(reservationStatus(order.reservationId())).isEqualTo("PAYMENT_PENDING");
        assertThat(stock(order.productId())).isEqualTo(new StockSnapshot(10, 1));
    }

    /** The transitions only join a transaction; alone they would commit an attempt change without the rest. */
    @Test
    void theTransitionsRefuseToRunWithoutATransaction() {
        PendingOrder order = pendingOrder(1);

        assertThatThrownBy(() -> transitions.succeed(order.attemptId()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> transitions.recordDispatch(order.attemptId()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(attemptStatus(order.attemptId())).isEqualTo("PENDING");
    }

    private void assertRolledBack(PendingOrder order, BooleanSupplier transition, String message) {
        // The attempt must have been dispatched for any outcome (ck_payment_attempts_dispatched_before_outcome).
        dispatch(order);
        long eventsBefore = count("outbox_events");
        StockSnapshot stockBefore = stock(order.productId());

        assertThatThrownBy(() -> inTransaction(transition::getAsBoolean)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(message);

        assertThat(attemptStatus(order.attemptId())).isEqualTo("PENDING");
        assertThat(count("outbox_events")).isEqualTo(eventsBefore);
        assertThat(stock(order.productId())).isEqualTo(stockBefore);
    }

    private void dispatch(PendingOrder order) {
        jdbcClient.sql("""
                        UPDATE payment_attempts
                           SET authorization_started_at = COALESCE(authorization_started_at, clock_timestamp()),
                               authorize_request_count = GREATEST(authorize_request_count, 1)
                         WHERE id = :id
                        """).param("id", order.attemptId()).update();
    }

    /** Puts the attempt in {@code status} with the columns that status requires (DatabaseDesign.md §3.9). */
    private void moveAttempt(PendingOrder order, String status) {
        jdbcClient.sql("""
                        UPDATE payment_attempts
                           SET status = :status,
                               authorization_started_at = clock_timestamp() - interval '1 minute',
                               authorize_request_count = 1,
                               failure_code = CASE WHEN :status = 'FAILED' THEN 'CARD_DECLINED' END,
                               next_reconcile_at = CASE WHEN :status = 'UNKNOWN' THEN clock_timestamp() END,
                               reconcile_deadline_at = CASE WHEN :status = 'UNKNOWN'
                                                            THEN clock_timestamp() + interval '15 minutes' END
                         WHERE id = :id
                        """).param("id", order.attemptId()).param("status", status).update();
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
