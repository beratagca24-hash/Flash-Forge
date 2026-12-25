package com.flashforge.paymentsimulator;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

import com.flashforge.payment.application.PaymentGateway.Authorization;
import com.flashforge.payment.application.PaymentGateway.AuthorizationStatus;
import com.flashforge.payment.application.PaymentGateway.QueryStatus;
import com.flashforge.payment.application.PaymentGateway.VoidResult;
import com.flashforge.payment.application.PaymentGateway.VoidStatus;
import com.flashforge.paymentsimulator.PaymentSimulator.Scenario;
import com.flashforge.support.PostgresIntegrationTest;
import com.flashforge.support.Repetitions;

/**
 * PAY-001: the simulator's state machine (ADR-008, {@code Architecture.md} §6.7) against a real PostgreSQL, through
 * its own pool and schema. Every cell of the matrix (S-01), repeated operations (S-02, S-04, S-05), a different
 * amount or currency (S-03, P-09 (c)), the scenario chosen only by the creating request (ADR-008 §5a), and the races
 * that the row lock decides: authorize against void from {@code NOT_FOUND} and {@code PENDING} (S-06, 500 rounds
 * each), resolve against void (S-07) and 20 concurrent authorizes of one ID (P-09 (a)). The client and the chaos
 * decorator are in {@link PaymentGatewayIT}.
 */
class PaymentSimulatorIT extends PostgresIntegrationTest {

    private static final BigDecimal AMOUNT = new BigDecimal("299.80");
    private static final int RACE_ROUNDS = 500;

    @Autowired
    private PaymentSimulator simulator;

    @Autowired
    private SimulatorPaymentGateway simulatorGateway;

    @AfterEach
    void restoreDefaultScenario() {
        simulator.setDefaultScenario(Scenario.SUCCEED);
    }

    /**
     * S-01: every cell of the matrix — answer and final state. {@code VOIDED} is tried both as a tombstone (void
     * first) and as a voided {@code PENDING} row; {@code NOT_FOUND} authorize uses the default scenario
     * {@code SUCCEED}.
     */
    @ParameterizedTest(name = "{1} on {0} -> {2}, then {3}")
    @CsvSource({
            "NOT_FOUND, authorize, SUCCEEDED, SUCCEEDED",
            "NOT_FOUND, query, NOT_FOUND, NOT_FOUND",
            "NOT_FOUND, void, VOIDED, VOIDED",
            "NOT_FOUND, resolve, false, NOT_FOUND",
            "PENDING, authorize, PENDING, PENDING",
            "PENDING, query, PENDING, PENDING",
            "PENDING, void, VOIDED, VOIDED",
            "PENDING, resolve, true, SUCCEEDED",
            "SUCCEEDED, authorize, SUCCEEDED, SUCCEEDED",
            "SUCCEEDED, query, SUCCEEDED, SUCCEEDED",
            "SUCCEEDED, void, ALREADY_SUCCEEDED, SUCCEEDED",
            "SUCCEEDED, resolve, false, SUCCEEDED",
            "FAILED, authorize, FAILED, FAILED",
            "FAILED, query, FAILED, FAILED",
            "FAILED, void, ALREADY_FAILED, FAILED",
            "FAILED, resolve, false, FAILED",
            "TOMBSTONE, authorize, VOIDED, VOIDED",
            "TOMBSTONE, query, VOIDED, VOIDED",
            "TOMBSTONE, void, VOIDED, VOIDED",
            "TOMBSTONE, resolve, false, VOIDED",
            "VOIDED_PENDING, authorize, VOIDED, VOIDED",
            "VOIDED_PENDING, query, VOIDED, VOIDED",
            "VOIDED_PENDING, void, VOIDED, VOIDED",
            "VOIDED_PENDING, resolve, false, VOIDED"})
    void s01EveryCellOfTheMatrix(String state, String operation, String answer, String finalState) {
        UUID id = prepare(state);
        Map<String, Object> before = row(id);

        String actual = switch (operation) {
            case "authorize" -> simulator.authorize(id, AMOUNT, "TRY").status().name();
            case "query" -> simulator.query(id).status().name();
            case "void" -> simulator.voidPayment(id).status().name();
            case "resolve" -> String.valueOf(simulator.resolve(id, Scenario.SUCCEED, null));
            default -> throw new IllegalArgumentException(operation);
        };

        assertThat(actual).isEqualTo(answer);
        assertThat(statusOf(id)).isEqualTo(finalState);
        if (state.equals("FAILED")) {
            assertThat(row(id)).containsEntry("failure_code", "INSUFFICIENT_FUNDS");
        }
        if (!operation.equals("authorize") && !before.isEmpty() && answer.equals(finalState)) {
            // Only authorize counts requests; nothing but a state change alters the row.
            assertThat(row(id).get("authorize_calls")).isEqualTo(before.get("authorize_calls"));
        }
    }

    /** The other scenarios of a new row: {@code FAIL} with the override's code, {@code HOLD} → {@code PENDING}. */
    @Test
    void aNewRowIsDecidedByItsScenario() {
        UUID declined = UUID.randomUUID();
        UUID held = UUID.randomUUID();
        UUID declinedWithoutCode = UUID.randomUUID();
        simulator.overrideScenario(declined, Scenario.FAIL, "DO_NOT_HONOR");
        simulator.overrideScenario(held, Scenario.HOLD, null);
        simulator.overrideScenario(declinedWithoutCode, Scenario.FAIL, null);

        assertThat(simulator.authorize(declined, AMOUNT, "TRY"))
                .isEqualTo(new Authorization(AuthorizationStatus.FAILED, "DO_NOT_HONOR"));
        assertThat(simulator.authorize(held, AMOUNT, "TRY").status()).isEqualTo(AuthorizationStatus.PENDING);
        assertThat(simulator.authorize(declinedWithoutCode, AMOUNT, "TRY"))
                .isEqualTo(new Authorization(AuthorizationStatus.FAILED, "CARD_DECLINED"));
        assertThat(row(held)).containsEntry("failure_code", null).containsEntry("authorize_calls", 1);
    }

    /** S-02: the same authorize twice → the same decision, one row, two requests counted. */
    @RepeatedTest(Repetitions.CHAOS)
    void s02ARepeatedAuthorizeReturnsTheFirstDecision() {
        UUID id = UUID.randomUUID();
        simulator.overrideScenario(id, Scenario.FAIL, "INSUFFICIENT_FUNDS");

        Authorization first = simulator.authorize(id, AMOUNT, "TRY");
        Authorization second = simulator.authorize(id, new BigDecimal("299.8"), "TRY");

        assertThat(second).isEqualTo(first).isEqualTo(new Authorization(AuthorizationStatus.FAILED,
                "INSUFFICIENT_FUNDS"));
        assertThat(rows(id)).isEqualTo(1);
        assertThat(row(id)).containsEntry("authorize_calls", 2);
    }

    /**
     * ADR-008 §5a: the scenario is chosen only by the request that creates the row. Neither a later override nor a
     * new default scenario changes a recorded decision.
     */
    @Test
    void aLaterScenarioDoesNotChangeARecordedDecision() {
        UUID id = UUID.randomUUID();
        simulator.overrideScenario(id, Scenario.FAIL, null);
        simulator.authorize(id, AMOUNT, "TRY");

        simulator.overrideScenario(id, Scenario.SUCCEED, null);
        simulator.setDefaultScenario(Scenario.HOLD);

        assertThat(simulator.authorize(id, AMOUNT, "TRY").status()).isEqualTo(AuthorizationStatus.FAILED);
        assertThat(simulator.authorize(UUID.randomUUID(), AMOUNT, "TRY").status())
                .isEqualTo(AuthorizationStatus.PENDING);
    }

    /** S-03 and P-09 (c): the same ID with another amount or currency → {@code INVALID_REQUEST}; the row unchanged. */
    @RepeatedTest(Repetitions.CHAOS)
    void s03AnotherAmountOrCurrencyIsAnInvalidRequestAndChangesNothing() {
        UUID id = UUID.randomUUID();
        simulator.authorize(id, AMOUNT, "TRY");
        Map<String, Object> before = row(id);

        assertThat(simulator.authorize(id, new BigDecimal("299.81"), "TRY").status())
                .isEqualTo(AuthorizationStatus.INVALID_REQUEST);
        assertThat(simulator.authorize(id, AMOUNT, "EUR").status()).isEqualTo(AuthorizationStatus.INVALID_REQUEST);

        assertThat(row(id)).isEqualTo(before);
    }

    /** S-04: void twice → {@code VOIDED} twice; on a decided row the same {@code ALREADY_*} twice. */
    @Test
    void s04ARepeatedVoidReturnsTheSameAnswer() {
        UUID held = UUID.randomUUID();
        simulator.overrideScenario(held, Scenario.HOLD, null);
        simulator.authorize(held, AMOUNT, "TRY");
        UUID declined = UUID.randomUUID();
        simulator.overrideScenario(declined, Scenario.FAIL, "LOST_CARD");
        simulator.authorize(declined, AMOUNT, "TRY");

        assertThat(simulator.voidPayment(held)).isEqualTo(simulator.voidPayment(held))
                .isEqualTo(new VoidResult(VoidStatus.VOIDED, null));
        assertThat(simulator.voidPayment(declined)).isEqualTo(simulator.voidPayment(declined))
                .isEqualTo(new VoidResult(VoidStatus.ALREADY_FAILED, "LOST_CARD"));
    }

    /** S-05: a void before any authorize leaves a tombstone; the late authorize gets {@code VOIDED}, counted. */
    @Test
    void s05AVoidBeforeAuthorizeRefusesTheLateAuthorize() {
        UUID id = UUID.randomUUID();

        assertThat(simulator.voidPayment(id).status()).isEqualTo(VoidStatus.VOIDED);
        assertThat(row(id)).containsEntry("status", "VOIDED").containsEntry("amount", null)
                .containsEntry("currency", null).containsEntry("authorize_calls", 0);

        assertThat(simulator.authorize(id, AMOUNT, "TRY").status()).isEqualTo(AuthorizationStatus.VOIDED);
        assertThat(row(id)).containsEntry("status", "VOIDED").containsEntry("amount", null)
                .containsEntry("authorize_calls", 1);
        assertThat(simulator.query(id).status()).isEqualTo(QueryStatus.VOIDED);
    }

    /**
     * S-06: authorize and void of one ID meet at a barrier, 500 times from {@code NOT_FOUND} (scenarios rotating)
     * and 500 times from {@code PENDING}. Exactly one wins each time; the answers form a consistent pair and match
     * the final state: (SUCCEEDED, ALREADY_SUCCEEDED), (FAILED, ALREADY_FAILED), (VOIDED, VOIDED) or (PENDING,
     * VOIDED). Never a second row.
     */
    @Test
    void s06AuthorizeAndVoidRaceToExactlyOneWinner() throws Exception {
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 2 * RACE_ROUNDS; round++) {
                boolean fromPending = round >= RACE_ROUNDS;
                UUID id = UUID.randomUUID();
                Scenario scenario = fromPending ? Scenario.HOLD : Scenario.values()[round % 3];
                simulator.overrideScenario(id, scenario, scenario == Scenario.FAIL ? "RACE" : null);
                if (fromPending) {
                    simulator.authorize(id, AMOUNT, "TRY");
                }
                CyclicBarrier barrier = new CyclicBarrier(2);
                Future<Authorization> authorize = threads.submit(() -> {
                    barrier.await();
                    return simulator.authorize(id, AMOUNT, "TRY");
                });
                Future<VoidResult> voiding = threads.submit(() -> {
                    barrier.await();
                    return simulator.voidPayment(id);
                });
                String pair = authorize.get(30, TimeUnit.SECONDS).status() + "/"
                        + voiding.get(30, TimeUnit.SECONDS).status();
                String finalState = statusOf(id);

                assertThat(pair + " -> " + finalState).as("round %d (%s, from %s)", round, scenario,
                        fromPending ? "PENDING" : "NOT_FOUND")
                        .isIn("SUCCEEDED/ALREADY_SUCCEEDED -> SUCCEEDED", "FAILED/ALREADY_FAILED -> FAILED",
                                "VOIDED/VOIDED -> VOIDED", "PENDING/VOIDED -> VOIDED");
                assertThat(rows(id)).isEqualTo(1);
            }
        } finally {
            threads.shutdownNow();
        }
    }

    /** S-07: a {@code HOLD} row; resolve and void meet at a barrier — one wins, the loser has no effect. */
    @Test
    void s07ResolveAndVoidRaceToExactlyOneWinner() throws Exception {
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 200; round++) {
                UUID id = UUID.randomUUID();
                simulator.overrideScenario(id, Scenario.HOLD, null);
                simulator.authorize(id, AMOUNT, "TRY");
                CyclicBarrier barrier = new CyclicBarrier(2);
                Future<Boolean> resolve = threads.submit(() -> {
                    barrier.await();
                    return simulator.resolve(id, Scenario.SUCCEED, null);
                });
                Future<VoidResult> voiding = threads.submit(() -> {
                    barrier.await();
                    return simulator.voidPayment(id);
                });
                String outcome = resolve.get(30, TimeUnit.SECONDS) + "/" + voiding.get(30, TimeUnit.SECONDS).status()
                        + " -> " + statusOf(id);

                assertThat(outcome).as("round %d", round)
                        .isIn("true/ALREADY_SUCCEEDED -> SUCCEEDED", "false/VOIDED -> VOIDED");
            }
        } finally {
            threads.shutdownNow();
        }
    }

    /**
     * P-09 (a): 20 authorizes of one ID meet at a barrier and go through the gateway client: one row, 20 requests
     * counted, the same decision for everyone.
     */
    @RepeatedTest(Repetitions.CHAOS)
    void p09aConcurrentAuthorizesOfOneIdCreateOneRowAndOneDecision() throws Exception {
        UUID id = UUID.randomUUID();
        int requests = 20;
        ExecutorService threads = Executors.newFixedThreadPool(requests);
        try {
            CyclicBarrier barrier = new CyclicBarrier(requests);
            List<Future<Authorization>> answers = new ArrayList<>();
            for (int i = 0; i < requests; i++) {
                answers.add(threads.submit(() -> {
                    barrier.await();
                    return simulatorGateway.authorize(id, AMOUNT, "TRY");
                }));
            }
            for (Future<Authorization> answer : answers) {
                assertThat(answer.get(30, TimeUnit.SECONDS))
                        .isEqualTo(new Authorization(AuthorizationStatus.SUCCEEDED, null));
            }
        } finally {
            threads.shutdownNow();
        }

        assertThat(rows(id)).isEqualTo(1);
        assertThat(row(id)).containsEntry("status", "SUCCEEDED").containsEntry("authorize_calls", requests);
    }

    private UUID prepare(String state) {
        UUID id = UUID.randomUUID();
        switch (state) {
            case "NOT_FOUND" -> {
            }
            case "PENDING", "VOIDED_PENDING" -> {
                simulator.overrideScenario(id, Scenario.HOLD, null);
                simulator.authorize(id, AMOUNT, "TRY");
                if (state.equals("VOIDED_PENDING")) {
                    simulator.voidPayment(id);
                }
            }
            case "SUCCEEDED" -> {
                simulator.overrideScenario(id, Scenario.SUCCEED, null);
                simulator.authorize(id, AMOUNT, "TRY");
            }
            case "FAILED" -> {
                simulator.overrideScenario(id, Scenario.FAIL, "INSUFFICIENT_FUNDS");
                simulator.authorize(id, AMOUNT, "TRY");
            }
            case "TOMBSTONE" -> simulator.voidPayment(id);
            default -> throw new IllegalArgumentException(state);
        }
        return id;
    }

    private String statusOf(UUID id) {
        return jdbcClient.sql("SELECT status FROM payment_simulator.simulated_payments WHERE payment_attempt_id = :id")
                .param("id", id).query(String.class).optional().orElse("NOT_FOUND");
    }

    private Map<String, Object> row(UUID id) {
        return jdbcClient.sql("""
                        SELECT status, amount, currency, failure_code, authorize_calls, updated_at
                          FROM payment_simulator.simulated_payments WHERE payment_attempt_id = :id
                        """).param("id", id).query().listOfRows().stream().findFirst().orElse(Map.of());
    }

    private long rows(UUID id) {
        return jdbcClient.sql("SELECT count(*) FROM payment_simulator.simulated_payments WHERE payment_attempt_id = :id")
                .param("id", id).query(Long.class).single();
    }
}
