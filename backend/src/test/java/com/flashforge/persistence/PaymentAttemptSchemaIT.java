package com.flashforge.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;

import com.flashforge.support.PostgresIntegrationTest;

/** DB-007: the payment attempt table enforces the rules of DatabaseDesign.md §3.9. */
class PaymentAttemptSchemaIT extends PostgresIntegrationTest {

    private static final String DISPATCHED = ", authorization_started_at, authorize_request_count";
    private static final String DISPATCHED_VALUES = ", clock_timestamp(), 1";
    private static final String SCHEDULED = ", next_reconcile_at, reconcile_deadline_at";
    private static final String SCHEDULED_VALUES = ", clock_timestamp(), clock_timestamp() + interval '15 minutes'";
    private static final String LEASE = ", locked_by, locked_at, locked_until";
    private static final String LEASE_VALUES =
            ", 'instance-1:token', clock_timestamp(), clock_timestamp() + interval '30 seconds'";

    /** The smallest valid column set of each status. */
    private static final Map<String, String[]> VALID = Map.of(
            "PENDING", new String[] {"", ""},
            "UNKNOWN", new String[] {DISPATCHED + SCHEDULED, DISPATCHED_VALUES + SCHEDULED_VALUES},
            "SUCCEEDED", new String[] {DISPATCHED, DISPATCHED_VALUES},
            "FAILED", new String[] {DISPATCHED + ", failure_code", DISPATCHED_VALUES + ", 'CARD_DECLINED'"},
            "VOIDED", new String[] {DISPATCHED, DISPATCHED_VALUES});

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "UNKNOWN", "SUCCEEDED", "FAILED", "VOIDED"})
    void acceptsEveryStatusOfTheStateMachine(String status) {
        UUID order = anOrder();

        assertThatCode(() -> insert(order, status, VALID.get(status)[0], VALID.get(status)[1]))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"CANCELLED", "PENDING_PAYMENT", "pending", ""})
    void rejectsAnUnknownStatus(String status) {
        UUID order = anOrder();

        assertViolates("ck_payment_attempts_status", () -> insert(order, status, DISPATCHED, DISPATCHED_VALUES));
    }

    @Test
    void allowsOneAttemptNumberPerOrder() {
        UUID order = anOrder();
        insert(order, "PENDING", "", "");

        assertViolates("uq_payment_attempts_order_attempt", () -> insert(order, "PENDING", "", ""));
    }

    @Test
    void rejectsAnUnknownOrderAndKeepsTheOrderOfAnAttempt() {
        assertViolates("fk_payment_attempts_order", () -> insert(UUID.randomUUID(), "PENDING", "", ""));

        UUID order = anOrder();
        insert(order, "PENDING", "", "");
        assertViolates("fk_payment_attempts_order",
                () -> jdbcClient.sql("DELETE FROM orders WHERE id = :id").param("id", order).update());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void rejectsANonPositiveAttemptNumber(int attemptNumber) {
        UUID order = anOrder();

        assertViolates("ck_payment_attempts_attempt_number_positive",
                () -> insert(order, attemptNumber, "SIMULATED", "PENDING", "10.00", "TRY", "", ""));
    }

    @Test
    void rejectsAProviderOtherThanTheSimulator() {
        UUID order = anOrder();

        assertViolates("ck_payment_attempts_provider",
                () -> insert(order, 1, "STRIPE", "PENDING", "10.00", "TRY", "", ""));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.00", "-1.00"})
    void rejectsANonPositiveAmount(String amount) {
        UUID order = anOrder();

        assertViolates("ck_payment_attempts_amount_positive",
                () -> insert(order, 1, "SIMULATED", "PENDING", amount, "TRY", "", ""));
    }

    @ParameterizedTest
    @ValueSource(strings = {"try", "TR", "TRYY"})
    void rejectsAMalformedCurrency(String currency) {
        UUID order = anOrder();

        assertThatThrownBy(() -> insert(order, 1, "SIMULATED", "PENDING", "10.00", currency, "", ""))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void aFailedAttemptHasAFailureCode() {
        UUID order = anOrder();

        assertViolates("ck_payment_attempts_failure_code",
                () -> insert(order, "FAILED", DISPATCHED, DISPATCHED_VALUES));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "SUCCEEDED", "VOIDED"})
    void onlyAFailedAttemptHasAFailureCode(String status) {
        UUID order = anOrder();

        assertViolates("ck_payment_attempts_failure_code", () -> insert(order, status,
                VALID.get(status)[0] + ", failure_code", VALID.get(status)[1] + ", 'CARD_DECLINED'"));
    }

    @Test
    void anUnknownAttemptHasAReconciliationScheduleAndDeadline() {
        UUID order = anOrder();

        assertViolates("ck_payment_attempts_unknown_is_scheduled", () -> insert(order, "UNKNOWN",
                DISPATCHED + ", reconcile_deadline_at", DISPATCHED_VALUES + ", clock_timestamp()"));
        assertViolates("ck_payment_attempts_unknown_is_scheduled", () -> insert(order, "UNKNOWN",
                DISPATCHED + ", next_reconcile_at", DISPATCHED_VALUES + ", clock_timestamp()"));
    }

    @Test
    void aLeaseIsEitherCompleteOrAbsent() {
        UUID order = anOrder();
        String unknown = DISPATCHED + SCHEDULED;
        String unknownValues = DISPATCHED_VALUES + SCHEDULED_VALUES;

        assertViolates("ck_payment_attempts_lease_complete",
                () -> insert(order, "UNKNOWN", unknown + ", locked_by", unknownValues + ", 'instance-1:token'"));
        assertViolates("ck_payment_attempts_lease_complete", () -> insert(order, "UNKNOWN",
                unknown + ", locked_by, locked_until",
                unknownValues + ", 'instance-1:token', clock_timestamp() + interval '30 seconds'"));
        assertThatCode(() -> insert(order, "UNKNOWN", unknown + LEASE, unknownValues + LEASE_VALUES))
                .doesNotThrowAnyException();
    }

    /** Releasing a lease clears all three columns; leaving locked_at behind is rejected. */
    @Test
    void releasingALeaseClearsLockedAtToo() {
        UUID attempt = insert(anOrder(), "UNKNOWN", DISPATCHED + SCHEDULED + LEASE,
                DISPATCHED_VALUES + SCHEDULED_VALUES + LEASE_VALUES);

        assertViolates("ck_payment_attempts_lease_complete", () -> jdbcClient.sql("""
                        UPDATE payment_attempts SET reconcile_attempts = reconcile_attempts + 1,
                               locked_by = NULL, locked_until = NULL
                         WHERE id = :id AND status = 'UNKNOWN' AND locked_by = 'instance-1:token'
                        """).param("id", attempt).update());
        assertThat(jdbcClient.sql("""
                        UPDATE payment_attempts SET reconcile_attempts = reconcile_attempts + 1,
                               locked_by = NULL, locked_at = NULL, locked_until = NULL
                         WHERE id = :id AND status = 'UNKNOWN' AND locked_by = 'instance-1:token'
                        """).param("id", attempt).update()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "SUCCEEDED", "FAILED", "VOIDED"})
    void onlyAnUnknownAttemptIsLeased(String status) {
        UUID order = anOrder();
        String columns = status.equals("PENDING") ? DISPATCHED : VALID.get(status)[0];
        String values = status.equals("PENDING") ? DISPATCHED_VALUES : VALID.get(status)[1];

        assertViolates("ck_payment_attempts_lease_only_unknown",
                () -> insert(order, status, columns + LEASE, values + LEASE_VALUES));
    }

    /** A terminal transition from reconciliation clears the lease in the same statement. */
    @Test
    void aTerminalTransitionClearsTheLeaseInTheSameStatement() {
        UUID attempt = insert(anOrder(), "UNKNOWN", DISPATCHED + SCHEDULED + LEASE,
                DISPATCHED_VALUES + SCHEDULED_VALUES + LEASE_VALUES);

        assertViolates("ck_payment_attempts_lease_only_unknown", () -> jdbcClient.sql("""
                        UPDATE payment_attempts SET status = 'SUCCEEDED'
                         WHERE id = :id AND status = 'UNKNOWN' AND locked_by = 'instance-1:token'
                        """).param("id", attempt).update());
        assertThat(jdbcClient.sql("""
                        UPDATE payment_attempts
                           SET status = 'SUCCEEDED', locked_by = NULL, locked_at = NULL, locked_until = NULL
                         WHERE id = :id AND status = 'UNKNOWN' AND locked_by = 'instance-1:token'
                        """).param("id", attempt).update()).isEqualTo(1);
    }

    /** Architecture.md §6.0 rule 4a: an attempt that was never sent stays PENDING. */
    @ParameterizedTest
    @ValueSource(strings = {"UNKNOWN", "SUCCEEDED", "FAILED", "VOIDED"})
    void anAttemptThatWasNeverDispatchedCannotLeavePending(String status) {
        UUID order = anOrder();
        String columns = switch (status) {
            case "UNKNOWN" -> SCHEDULED;
            case "FAILED" -> ", failure_code";
            default -> "";
        };
        String values = switch (status) {
            case "UNKNOWN" -> SCHEDULED_VALUES;
            case "FAILED" -> ", 'CARD_DECLINED'";
            default -> "";
        };

        assertViolates("ck_payment_attempts_dispatched_before_outcome", () -> insert(order, status, columns, values));
    }

    @Test
    void theDispatchTimeAndTheRequestCountAreSetTogether() {
        UUID order = anOrder();

        assertViolates("ck_payment_attempts_dispatch_count",
                () -> insert(order, "PENDING", ", authorization_started_at", ", clock_timestamp()"));
        assertViolates("ck_payment_attempts_dispatch_count",
                () -> insert(order, "PENDING", ", authorize_request_count", ", 1"));
    }

    @Test
    void rejectsNegativeCounters() {
        UUID order = anOrder();

        assertViolates("ck_payment_attempts_authorize_request_count_non_negative",
                () -> insert(order, "PENDING", DISPATCHED, ", clock_timestamp(), -1"));
        assertViolates("ck_payment_attempts_reconcile_attempts_non_negative",
                () -> insert(order, "PENDING", ", reconcile_attempts", ", -1"));
    }

    /** The D0 statement of Architecture.md §6.3: the first dispatch time stays, the count grows. */
    @Test
    void theDispatchRecordKeepsTheFirstTimeAndCountsEveryRequest() {
        UUID attempt = insert(anOrder(), "PENDING", "", "");

        dispatch(attempt);
        OffsetDateTime firstDispatch = jdbcClient.sql("SELECT authorization_started_at FROM payment_attempts WHERE id = :id")
                .param("id", attempt).query(OffsetDateTime.class).single();
        dispatch(attempt);

        assertThat(jdbcClient.sql("SELECT authorization_started_at FROM payment_attempts WHERE id = :id")
                .param("id", attempt).query(OffsetDateTime.class).single()).isEqualTo(firstDispatch);
        assertThat(jdbcClient.sql("SELECT authorize_request_count FROM payment_attempts WHERE id = :id")
                .param("id", attempt).query(Integer.class).single()).isEqualTo(2);
    }

    @Test
    void setsUpdatedAtFromTheDatabaseClockOnUpdate() {
        UUID attempt = insert(anOrder(), "PENDING", "", "");
        OffsetDateTime before = updatedAt(attempt);

        jdbcClient.sql("UPDATE payment_attempts SET correlation_id = 'c-1' WHERE id = :id").param("id", attempt).update();

        assertThat(updatedAt(attempt)).isAfter(before);
    }

    @Test
    void indexesTheReconciliationClaimAndTheOverdueQueryOnUnknownAttemptsOnly() {
        assertThat(indexDefinition("ix_payment_attempts_unknown_next_reconcile"))
                .contains("(next_reconcile_at)").contains("WHERE").contains("'UNKNOWN'");
        assertThat(indexDefinition("ix_payment_attempts_unknown_deadline"))
                .contains("(reconcile_deadline_at)").contains("WHERE").contains("'UNKNOWN'");
    }

    @Test
    void indexesStalePendingRecoveryOnDispatchedAttemptsOnly() {
        assertThat(indexDefinition("ix_payment_attempts_stale_pending"))
                .contains("(authorization_started_at)").contains("'PENDING'")
                .contains("authorization_started_at IS NOT NULL");
    }

    @Test
    void indexesTheNotDispatchedMetricOnUndispatchedAttemptsOnly() {
        assertThat(indexDefinition("ix_payment_attempts_not_dispatched"))
                .contains("(created_at)").contains("'PENDING'")
                .contains("authorization_started_at IS NULL");
    }

    private void dispatch(UUID attempt) {
        int updated = jdbcClient.sql("""
                        UPDATE payment_attempts
                           SET authorization_started_at = COALESCE(authorization_started_at, clock_timestamp()),
                               authorize_request_count  = authorize_request_count + 1,
                               updated_at = clock_timestamp()
                         WHERE id = :id AND status = 'PENDING'
                        """).param("id", attempt).update();
        assertThat(updated).isEqualTo(1);
    }

    private String indexDefinition(String name) {
        return jdbcClient.sql("SELECT indexdef FROM pg_indexes WHERE schemaname = 'flashforge' AND indexname = :name")
                .param("name", name).query(String.class).single();
    }

    private OffsetDateTime updatedAt(UUID attempt) {
        return jdbcClient.sql("SELECT updated_at FROM payment_attempts WHERE id = :id")
                .param("id", attempt).query(OffsetDateTime.class).single();
    }

    private UUID anOrder() {
        UUID customer = testData.createUser();
        UUID reservation = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO reservations (id, customer_id, campaign_id, status, expires_at)
                        VALUES (:id, :customer, :campaign, 'PAYMENT_PENDING', clock_timestamp() + interval '10 minutes')
                        """)
                .param("id", reservation)
                .param("customer", customer)
                .param("campaign", testData.createDraftCampaign())
                .update();
        UUID order = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO orders (id, order_number, reservation_id, customer_id, status, total_amount, currency)
                        VALUES (:id, :orderNumber, :reservation, :customer, 'PENDING_PAYMENT', 10.00, 'TRY')
                        """)
                .param("id", order)
                .param("orderNumber", "FF-" + order.toString().substring(0, 8))
                .param("reservation", reservation)
                .param("customer", customer)
                .update();
        return order;
    }

    private UUID insert(UUID order, String status, String extraColumns, String extraValues) {
        return insert(order, 1, "SIMULATED", status, "10.00", "TRY", extraColumns, extraValues);
    }

    private UUID insert(UUID order, int attemptNumber, String provider, String status, String amount, String currency,
            String extraColumns, String extraValues) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO payment_attempts (id, order_id, attempt_number, provider, status, amount, currency%s)
                        VALUES (:id, :order, :attemptNumber, :provider, :status, CAST(:amount AS numeric), :currency%s)
                        """.formatted(extraColumns, extraValues))
                .param("id", id)
                .param("order", order)
                .param("attemptNumber", attemptNumber)
                .param("provider", provider)
                .param("status", status)
                .param("amount", amount)
                .param("currency", currency)
                .update();
        return id;
    }

    private static void assertViolates(String constraint, Runnable statement) {
        assertThatThrownBy(statement::run)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }
}
