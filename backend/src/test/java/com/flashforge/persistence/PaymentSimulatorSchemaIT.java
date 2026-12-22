package com.flashforge.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.flashforge.support.PostgresIntegrationTest;
import com.zaxxer.hikari.HikariDataSource;

/**
 * DB-013: the payment simulator schema (DatabaseDesign.md §3.16, ADR-008). Rows are written through the simulator's
 * own pool with unqualified table names, as the simulator will write them; this also proves that the pool's
 * search_path reaches the tables.
 */
class PaymentSimulatorSchemaIT extends PostgresIntegrationTest {

    @Autowired
    @Qualifier("simulatorDataSource")
    private HikariDataSource simulatorPool;

    private JdbcClient simulator;

    @BeforeEach
    void useTheSimulatorPool() {
        simulator = JdbcClient.create(simulatorPool);
    }

    @Test
    void theTablesLiveInTheirOwnSchema() {
        List<String> tables = jdbcClient.sql("""
                        SELECT table_name FROM information_schema.tables
                         WHERE table_schema = 'payment_simulator' ORDER BY table_name
                        """).query(String.class).list();
        long inCoreSchema = jdbcClient.sql("""
                        SELECT count(*) FROM information_schema.tables
                         WHERE table_schema = 'flashforge' AND table_name IN ('simulated_payments', 'scenario_overrides')
                        """).query(Long.class).single();

        assertThat(tables).containsExactly("scenario_overrides", "simulated_payments");
        assertThat(inCoreSchema).isZero();
    }

    @Test
    void hasNoForeignKeyAndNoReferenceToTheCoreSchema() {
        long foreignKeys = jdbcClient.sql("""
                        SELECT count(*) FROM pg_constraint c JOIN pg_namespace n ON n.oid = c.connamespace
                         WHERE n.nspname = 'payment_simulator' AND c.contype = 'f'
                        """).query(Long.class).single();
        String triggerFunction = jdbcClient.sql("""
                        SELECT p.pronamespace::regnamespace::text
                          FROM pg_trigger t JOIN pg_proc p ON p.oid = t.tgfoid
                         WHERE t.tgname = 'simulated_payments_set_updated_at'
                        """).query(String.class).single();

        assertThat(foreignKeys).isZero();
        assertThat(triggerFunction).isEqualTo("payment_simulator");
    }

    @Test
    void acceptsEveryStoredStatus() {
        assertThatCode(() -> {
            insertPayment("PENDING", "10.00", "TRY", null, 1);
            insertPayment("SUCCEEDED", "10.00", "TRY", null, 1);
            insertPayment("FAILED", "10.00", "TRY", "CARD_DECLINED", 1);
            insertPayment("VOIDED", "10.00", "TRY", null, 1);
            insertPayment("VOIDED", null, null, null, 0);
        }).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"NOT_FOUND", "UNKNOWN", "ALREADY_FAILED", "pending", ""})
    void rejectsAStatusThatIsNotStored(String status) {
        assertViolates("ck_simulated_payments_status", () -> insertPayment(status, "10.00", "TRY", null, 1));
    }

    /** ADR-008 §5a: repeated authorize with the same ID is one row, one decision; only the counter grows. */
    @Test
    void aRepeatedAuthorizeKeepsOneRowAndItsDecision() {
        UUID id = UUID.randomUUID();

        authorize(id, "FAILED", "CARD_DECLINED");
        authorize(id, "SUCCEEDED", null);

        assertThat(simulator.sql("SELECT count(*) FROM simulated_payments").query(Long.class).single()).isEqualTo(1);
        assertThat(simulator.sql("SELECT status || ':' || failure_code || ':' || authorize_calls FROM simulated_payments")
                .query(String.class).single()).isEqualTo("FAILED:CARD_DECLINED:2");
        assertViolates("pk_simulated_payments", () -> simulator.sql("""
                        INSERT INTO simulated_payments (payment_attempt_id, status, amount, currency, authorize_calls)
                        VALUES (:id, 'SUCCEEDED', 10.00, 'TRY', 1)
                        """).param("id", id).update());
    }

    /** Architecture.md §6.7: void without a row leaves a tombstone; void of a decided payment changes nothing. */
    @Test
    void voidCreatesATombstoneAndDoesNotOverrideADecision() {
        UUID unknown = UUID.randomUUID();
        UUID succeeded = insertPayment("SUCCEEDED", "10.00", "TRY", null, 1);

        voidPayment(unknown);
        voidPayment(succeeded);
        authorize(unknown, "SUCCEEDED", null);

        assertThat(simulator.sql("""
                        SELECT status || ':' || coalesce(amount::text, '-') || ':' || authorize_calls
                          FROM simulated_payments WHERE payment_attempt_id = :id
                        """).param("id", unknown).query(String.class).single()).isEqualTo("VOIDED:-:1");
        assertThat(simulator.sql("SELECT status FROM simulated_payments WHERE payment_attempt_id = :id")
                .param("id", succeeded).query(String.class).single()).isEqualTo("SUCCEEDED");
    }

    @Test
    void amountAndCurrencyArePresentTogether() {
        assertViolates("ck_simulated_payments_amount_currency_together",
                () -> insertPayment("VOIDED", "10.00", null, null, 0));
        assertViolates("ck_simulated_payments_amount_currency_together",
                () -> insertPayment("VOIDED", null, "TRY", null, 0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "SUCCEEDED"})
    void onlyAVoidTombstoneHasNoAmount(String status) {
        assertViolates("ck_simulated_payments_tombstone_is_voided", () -> insertPayment(status, null, null, null, 0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.00", "-1.00"})
    void rejectsANonPositiveAmount(String amount) {
        assertViolates("ck_simulated_payments_amount_positive", () -> insertPayment("PENDING", amount, "TRY", null, 1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"try", "TR", "TRYY"})
    void rejectsAMalformedCurrency(String currency) {
        assertThatThrownBy(() -> insertPayment("PENDING", "10.00", currency, null, 1))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void aFailureCodeExistsExactlyForAFailedPayment() {
        assertViolates("ck_simulated_payments_failure_code", () -> insertPayment("FAILED", "10.00", "TRY", null, 1));
        assertViolates("ck_simulated_payments_failure_code",
                () -> insertPayment("SUCCEEDED", "10.00", "TRY", "CARD_DECLINED", 1));
    }

    @Test
    void rejectsANegativeAuthorizeCount() {
        assertViolates("ck_simulated_payments_authorize_calls_non_negative",
                () -> insertPayment("PENDING", "10.00", "TRY", null, -1));
    }

    @Test
    void setsUpdatedAtFromTheDatabaseClockOnUpdate() {
        UUID id = insertPayment("PENDING", "10.00", "TRY", null, 1);
        OffsetDateTime before = updatedAt(id);

        simulator.sql("UPDATE simulated_payments SET status = 'SUCCEEDED' WHERE payment_attempt_id = :id AND status = 'PENDING'")
                .param("id", id).update();

        assertThat(updatedAt(id)).isAfter(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SUCCEED", "FAIL", "HOLD"})
    void acceptsEveryScenarioOutcome(String outcome) {
        assertThatCode(() -> insertOverride(UUID.randomUUID(), outcome, null)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"SUCCEEDED", "PENDING", "DROP_RESPONSE", ""})
    void rejectsAnUnknownScenarioOutcome(String outcome) {
        assertViolates("ck_scenario_overrides_outcome", () -> insertOverride(UUID.randomUUID(), outcome, null));
    }

    @Test
    void onlyAFailScenarioCarriesAFailureCode() {
        assertThatCode(() -> insertOverride(UUID.randomUUID(), "FAIL", "CARD_DECLINED")).doesNotThrowAnyException();
        assertViolates("ck_scenario_overrides_failure_code",
                () -> insertOverride(UUID.randomUUID(), "SUCCEED", "CARD_DECLINED"));
        assertViolates("ck_scenario_overrides_failure_code",
                () -> insertOverride(UUID.randomUUID(), "HOLD", "CARD_DECLINED"));
    }

    @Test
    void allowsOneScenarioPerAttempt() {
        UUID id = UUID.randomUUID();
        insertOverride(id, "HOLD", null);

        assertViolates("pk_scenario_overrides", () -> insertOverride(id, "SUCCEED", null));
    }

    /** The authorize statement of DatabaseDesign.md §3.16; the decision is only made by the inserting request. */
    private void authorize(UUID id, String decidedStatus, String failureCode) {
        simulator.sql("""
                        INSERT INTO simulated_payments (payment_attempt_id, status, amount, currency, failure_code,
                                                        authorize_calls)
                        VALUES (:id, :status, 10.00, 'TRY', :failureCode, 1)
                        ON CONFLICT (payment_attempt_id)
                        DO UPDATE SET authorize_calls = simulated_payments.authorize_calls + 1
                        """)
                .param("id", id)
                .param("status", decidedStatus)
                .param("failureCode", failureCode)
                .update();
    }

    private void voidPayment(UUID id) {
        simulator.sql("""
                        INSERT INTO simulated_payments (payment_attempt_id, status) VALUES (:id, 'VOIDED')
                        ON CONFLICT (payment_attempt_id)
                        DO UPDATE SET status = 'VOIDED' WHERE simulated_payments.status = 'PENDING'
                        """).param("id", id).update();
    }

    private UUID insertPayment(String status, String amount, String currency, String failureCode, int authorizeCalls) {
        UUID id = UUID.randomUUID();
        simulator.sql("""
                        INSERT INTO simulated_payments (payment_attempt_id, status, amount, currency, failure_code,
                                                        authorize_calls)
                        VALUES (:id, :status, CAST(:amount AS numeric), :currency, :failureCode, :authorizeCalls)
                        """)
                .param("id", id)
                .param("status", status)
                .param("amount", amount)
                .param("currency", currency)
                .param("failureCode", failureCode)
                .param("authorizeCalls", authorizeCalls)
                .update();
        return id;
    }

    private void insertOverride(UUID id, String outcome, String failureCode) {
        simulator.sql("""
                        INSERT INTO scenario_overrides (payment_attempt_id, outcome, failure_code)
                        VALUES (:id, :outcome, :failureCode)
                        """)
                .param("id", id)
                .param("outcome", outcome)
                .param("failureCode", failureCode)
                .update();
    }

    private OffsetDateTime updatedAt(UUID id) {
        return simulator.sql("SELECT updated_at FROM simulated_payments WHERE payment_attempt_id = :id")
                .param("id", id).query(OffsetDateTime.class).single();
    }

    private static void assertViolates(String constraint, Runnable statement) {
        assertThatThrownBy(statement::run)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }
}
