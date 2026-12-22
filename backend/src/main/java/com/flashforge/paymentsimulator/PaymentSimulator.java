package com.flashforge.paymentsimulator;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.flashforge.payment.application.PaymentGateway.Authorization;
import com.flashforge.payment.application.PaymentGateway.AuthorizationStatus;
import com.flashforge.payment.application.PaymentGateway.Query;
import com.flashforge.payment.application.PaymentGateway.QueryStatus;
import com.flashforge.payment.application.PaymentGateway.VoidResult;
import com.flashforge.payment.application.PaymentGateway.VoidStatus;

/**
 * The payment simulator's "server" (PAY-001, ADR-008, {@code Architecture.md} §6.7): one row per payment attempt
 * in {@code payment_simulator.simulated_payments}, states {@code PENDING}, {@code SUCCEEDED}, {@code FAILED},
 * {@code VOIDED}; {@code NOT_FOUND} is only a query result.
 *
 * <p>Every state change is <b>one atomic SQL statement</b> on that row ({@code INSERT ... ON CONFLICT} or a
 * conditional {@code UPDATE}), run in autocommit on the simulator's own connection pool and schema: the simulator
 * never joins a core transaction and shares no object with the core schema. Concurrent operations on one attempt
 * are put in order by the row lock, so exactly one of them decides and the others read that decision
 * (linearizable per attempt, the basis of ADR-006's "no stock released without a definite outcome").
 *
 * <table>
 *   <caption>Transition matrix (§6.7; S-01)</caption>
 *   <tr><th>state</th><th>authorize</th><th>query</th><th>void</th><th>resolve (test, HOLD)</th></tr>
 *   <tr><td>NOT_FOUND</td><td>row by scenario → SUCCEEDED / FAILED / PENDING</td><td>NOT_FOUND</td>
 *       <td>VOIDED tombstone</td><td>—</td></tr>
 *   <tr><td>PENDING</td><td>PENDING</td><td>PENDING</td><td>→ VOIDED</td><td>→ SUCCEEDED / FAILED</td></tr>
 *   <tr><td>SUCCEEDED</td><td>SUCCEEDED</td><td>SUCCEEDED</td><td>ALREADY_SUCCEEDED</td><td>no effect</td></tr>
 *   <tr><td>FAILED</td><td>FAILED (same code)</td><td>FAILED</td><td>ALREADY_FAILED</td><td>no effect</td></tr>
 *   <tr><td>VOIDED</td><td>VOIDED (refused)</td><td>VOIDED</td><td>VOIDED</td><td>no effect</td></tr>
 * </table>
 *
 * <p>The scenario of an attempt ({@code SUCCEED}, {@code FAIL(code)}, {@code HOLD}) comes from
 * {@code scenario_overrides}, else from the default scenario, and is chosen <b>only</b> by the request that creates
 * the row (ADR-008 §5a): a repeated {@code authorize} only counts itself in {@code authorize_calls} (observation
 * only) and returns the recorded decision; one with a different amount or currency gets {@code INVALID_REQUEST} and
 * changes nothing.
 *
 * <p>The core never calls this class: it talks to the simulator through
 * {@link com.flashforge.payment.application.PaymentGateway} ({@link SimulatorPaymentGateway}). Tests and the demo
 * use the scenario methods.
 */
public class PaymentSimulator {

    private static final Logger log = LoggerFactory.getLogger(PaymentSimulator.class);

    private final JdbcClient jdbcClient;
    private final AtomicReference<Scenario> defaultScenario;
    private final String defaultFailureCode;

    /**
     * @param jdbcClient on the simulator's own pool ({@code search_path = payment_simulator}), autocommit
     * @param defaultFailureCode the code of a {@code FAIL} whose override names none
     */
    public PaymentSimulator(JdbcClient jdbcClient, Scenario defaultScenario, String defaultFailureCode) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient, "jdbcClient");
        this.defaultScenario = new AtomicReference<>(Objects.requireNonNull(defaultScenario, "defaultScenario"));
        this.defaultFailureCode = Objects.requireNonNull(defaultFailureCode, "defaultFailureCode");
    }

    /**
     * One statement: creates the row with the scenario's decision ({@code authorize_calls = 1}), or — on a
     * conflict with an existing row of the same amount and currency, or with a void tombstone — only counts the
     * request and returns the stored row. A conflict with another amount or currency changes nothing and is
     * answered {@code INVALID_REQUEST}.
     */
    public Authorization authorize(UUID paymentAttemptId, BigDecimal amount, String currency) {
        Objects.requireNonNull(paymentAttemptId, "paymentAttemptId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        Optional<Authorization> decided = jdbcClient.sql("""
                        INSERT INTO simulated_payments AS p
                               (payment_attempt_id, status, amount, currency, failure_code, authorize_calls)
                        SELECT :id,
                               CASE s.outcome WHEN 'SUCCEED' THEN 'SUCCEEDED' WHEN 'FAIL' THEN 'FAILED' ELSE 'PENDING' END,
                               :amount, :currency,
                               CASE WHEN s.outcome = 'FAIL' THEN coalesce(s.failure_code, :defaultFailureCode) END,
                               1
                          FROM (SELECT coalesce(o.outcome, :defaultOutcome) AS outcome, o.failure_code
                                  FROM (SELECT 1) AS one
                                  LEFT JOIN scenario_overrides o ON o.payment_attempt_id = :id) AS s
                        ON CONFLICT (payment_attempt_id) DO UPDATE
                           SET authorize_calls = p.authorize_calls + 1
                         WHERE p.amount IS NULL
                            OR (p.amount = EXCLUDED.amount AND p.currency = EXCLUDED.currency)
                        RETURNING p.status, p.failure_code
                        """)
                .param("id", paymentAttemptId)
                .param("amount", amount)
                .param("currency", currency)
                .param("defaultOutcome", defaultScenario.get().name())
                .param("defaultFailureCode", defaultFailureCode)
                .query((rs, rowNum) -> new Authorization(AuthorizationStatus.valueOf(rs.getString("status")),
                        rs.getString("failure_code")))
                .optional();
        // No row: the conflict's WHERE refused it — the ID exists with another amount or currency (never changed).
        Authorization answer = decided.orElseGet(() -> new Authorization(AuthorizationStatus.INVALID_REQUEST, null));
        log.info("Simulator authorize {} -> {}", paymentAttemptId, answer.status());
        return answer;
    }

    /** Reads the row; {@code NOT_FOUND} if there is none. Changes nothing. */
    public Query query(UUID paymentAttemptId) {
        Query answer = jdbcClient.sql("""
                        SELECT status, failure_code FROM simulated_payments WHERE payment_attempt_id = :id
                        """)
                .param("id", Objects.requireNonNull(paymentAttemptId, "paymentAttemptId"))
                .query((rs, rowNum) -> new Query(QueryStatus.valueOf(rs.getString("status")),
                        rs.getString("failure_code")))
                .optional()
                .orElseGet(() -> new Query(QueryStatus.NOT_FOUND, null));
        log.info("Simulator query {} -> {}", paymentAttemptId, answer.status());
        return answer;
    }

    /**
     * One statement decides: a missing row becomes a {@code VOIDED} tombstone (no amount, {@code authorize_calls =
     * 0}), a {@code PENDING} row becomes {@code VOIDED}; any other row is left as it is and read afterwards. The read
     * cannot see a changed decision, because every state it can find is final.
     */
    public VoidResult voidPayment(UUID paymentAttemptId) {
        Objects.requireNonNull(paymentAttemptId, "paymentAttemptId");
        boolean voided = jdbcClient.sql("""
                        INSERT INTO simulated_payments AS p (payment_attempt_id, status, authorize_calls)
                        VALUES (:id, 'VOIDED', 0)
                        ON CONFLICT (payment_attempt_id) DO UPDATE
                           SET status = 'VOIDED'
                         WHERE p.status = 'PENDING'
                        RETURNING p.status
                        """)
                .param("id", paymentAttemptId)
                .query(String.class)
                .optional()
                .isPresent();
        VoidResult answer = voided ? new VoidResult(VoidStatus.VOIDED, null) : finalStateAfterVoid(paymentAttemptId);
        log.info("Simulator void {} -> {}", paymentAttemptId, answer.status());
        return answer;
    }

    /**
     * Test only (ADR-008 §7): decides a {@code HOLD} attempt, {@code UPDATE ... WHERE status = 'PENDING'}. A row
     * that is not {@code PENDING} (decided, voided or missing) is not changed.
     *
     * @param outcome {@code SUCCEED} or {@code FAIL}
     * @param failureCode the code of a {@code FAIL}; the default code if {@code null}
     * @return whether the row changed
     */
    public boolean resolve(UUID paymentAttemptId, Scenario outcome, String failureCode) {
        Objects.requireNonNull(paymentAttemptId, "paymentAttemptId");
        if (outcome == Scenario.HOLD) {
            throw new IllegalArgumentException("resolve decides an attempt: SUCCEED or FAIL");
        }
        boolean fail = outcome == Scenario.FAIL;
        boolean changed = jdbcClient.sql("""
                        UPDATE simulated_payments
                           SET status = :status, failure_code = :failureCode
                         WHERE payment_attempt_id = :id AND status = 'PENDING'
                        """)
                .param("id", paymentAttemptId)
                .param("status", fail ? "FAILED" : "SUCCEEDED")
                .param("failureCode", fail ? Objects.requireNonNullElse(failureCode, defaultFailureCode) : null)
                .update() == 1;
        log.info("Simulator resolve {} as {} -> {}", paymentAttemptId, outcome, changed ? "changed" : "no effect");
        return changed;
    }

    /**
     * Test and demo only: the scenario of one attempt ({@code scenario_overrides}). It is read only by the
     * {@code authorize} that creates the attempt's row; setting it afterwards changes nothing (ADR-008 §5a).
     *
     * @param failureCode only for {@code FAIL}; {@code null} means the default code
     */
    public void overrideScenario(UUID paymentAttemptId, Scenario scenario, String failureCode) {
        Objects.requireNonNull(paymentAttemptId, "paymentAttemptId");
        Objects.requireNonNull(scenario, "scenario");
        if (failureCode != null && scenario != Scenario.FAIL) {
            throw new IllegalArgumentException("Only FAIL has a failure code");
        }
        jdbcClient.sql("""
                        INSERT INTO scenario_overrides (payment_attempt_id, outcome, failure_code)
                        VALUES (:id, :outcome, :failureCode)
                        ON CONFLICT (payment_attempt_id) DO UPDATE
                           SET outcome = EXCLUDED.outcome, failure_code = EXCLUDED.failure_code
                        """)
                .param("id", paymentAttemptId)
                .param("outcome", scenario.name())
                .param("failureCode", failureCode)
                .update();
    }

    /** The scenario of attempts without an override. */
    public Scenario defaultScenario() {
        return defaultScenario.get();
    }

    /** Test and demo only: changes the scenario of attempts without an override, for rows created from now on. */
    public void setDefaultScenario(Scenario scenario) {
        defaultScenario.set(Objects.requireNonNull(scenario, "scenario"));
    }

    /** The code recorded for a {@code FAIL} whose override names none. */
    public String defaultFailureCode() {
        return defaultFailureCode;
    }

    private VoidResult finalStateAfterVoid(UUID paymentAttemptId) {
        return jdbcClient.sql("""
                        SELECT status, failure_code FROM simulated_payments WHERE payment_attempt_id = :id
                        """)
                .param("id", paymentAttemptId)
                .query((rs, rowNum) -> switch (rs.getString("status")) {
                    case "SUCCEEDED" -> new VoidResult(VoidStatus.ALREADY_SUCCEEDED, null);
                    case "FAILED" -> new VoidResult(VoidStatus.ALREADY_FAILED, rs.getString("failure_code"));
                    case "VOIDED" -> new VoidResult(VoidStatus.VOIDED, null);
                    default -> throw new IllegalStateException("Void left payment " + paymentAttemptId + " in "
                            + rs.getString("status"));
                })
                .single();
    }

    /** How the simulator decides a new attempt (ADR-008 §7). */
    public enum Scenario {
        /** {@code SUCCEEDED}. */
        SUCCEED,
        /** {@code FAILED} with a decline code. */
        FAIL,
        /** {@code PENDING} until a test resolves it, or a void voids it. */
        HOLD
    }
}
