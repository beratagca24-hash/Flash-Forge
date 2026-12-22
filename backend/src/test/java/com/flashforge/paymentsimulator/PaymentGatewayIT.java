package com.flashforge.paymentsimulator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import com.flashforge.payment.application.PaymentGateway;
import com.flashforge.payment.application.PaymentGateway.Authorization;
import com.flashforge.payment.application.PaymentGateway.AuthorizationStatus;
import com.flashforge.payment.application.PaymentGateway.QueryStatus;
import com.flashforge.payment.application.PaymentGateway.VoidStatus;
import com.flashforge.payment.application.PaymentOutcomeUnknownException;
import com.flashforge.payment.application.PaymentRequestNotSentException;
import com.flashforge.paymentsimulator.ChaosPaymentGateway.Fault;
import com.flashforge.shared.correlation.CorrelationId;
import com.flashforge.support.PostgresIntegrationTest;

/**
 * PAY-001: the core's {@link PaymentGateway} on the simulator, with the chaos decorator of the test profile (ADR-008
 * §8, §9): the lost response (S-08), the dropped request, the delayed request that arrives after the client gave up
 * — also after a void (the tombstone refuses it, P-03's simulator part) — and the correlation ID travelling with the
 * request (O-11, simulator part). The client timeout itself is tested without a database in
 * {@code SimulatorPaymentGatewayTest}.
 */
@ExtendWith(OutputCaptureExtension.class)
class PaymentGatewayIT extends PostgresIntegrationTest {

    private static final BigDecimal AMOUNT = new BigDecimal("49.90");

    @Autowired
    private PaymentGateway gateway;

    @Autowired
    private ChaosPaymentGateway chaos;

    @Autowired
    private SimulatorPaymentGateway simulatorGateway;

    @AfterEach
    void resetChaos() {
        chaos.reset();
        MDC.clear();
    }

    /** The test profile's gateway is the chaos decorator in front of the simulator client (3 s timeout). */
    @Test
    void theGatewayIsTheChaosDecoratorInFrontOfTheSimulator() {
        assertThat(gateway).isSameAs(chaos);
        assertThat(simulatorGateway.timeout()).isEqualTo(Duration.ofSeconds(3));
        UUID id = UUID.randomUUID();

        assertThat(gateway.authorize(id, AMOUNT, "TRY")).isEqualTo(new Authorization(AuthorizationStatus.SUCCEEDED,
                null));
        assertThat(gateway.query(id).status()).isEqualTo(QueryStatus.SUCCEEDED);
        assertThat(gateway.voidAuthorization(id).status()).isEqualTo(VoidStatus.ALREADY_SUCCEEDED);
    }

    /** S-08: DROP_RESPONSE — the simulator commits, the client times out; a later query returns the real outcome. */
    @Test
    void s08ALostResponseIsATimeoutAndALaterQueryFindsTheOutcome() {
        UUID id = UUID.randomUUID();
        chaos.inject(Fault.DROP_RESPONSE);

        assertThatThrownBy(() -> gateway.authorize(id, AMOUNT, "TRY"))
                .isInstanceOf(PaymentOutcomeUnknownException.class).hasMessageContaining("DROP_RESPONSE");
        assertThat(statusOf(id)).isEqualTo("SUCCEEDED");

        chaos.clear();
        assertThat(gateway.query(id).status()).isEqualTo(QueryStatus.SUCCEEDED);
    }

    /** DROP_REQUEST: the request never reaches the simulator — "not sent", nothing recorded there. */
    @Test
    void aDroppedRequestIsNotSentAndLeavesNoTrace() {
        UUID id = UUID.randomUUID();
        chaos.inject(Fault.DROP_REQUEST);

        assertThatThrownBy(() -> gateway.authorize(id, AMOUNT, "TRY"))
                .isInstanceOf(PaymentRequestNotSentException.class);
        assertThatThrownBy(() -> gateway.voidAuthorization(id)).isInstanceOf(PaymentRequestNotSentException.class);

        assertThat(statusOf(id)).isEqualTo("NOT_FOUND");
    }

    /**
     * DELAY_REQUEST: the client gives up at once (unknown outcome); the request reaches the simulator only when
     * released and is decided then.
     */
    @Test
    void aDelayedRequestIsDecidedWhenItArrives() {
        UUID id = UUID.randomUUID();
        chaos.inject(Fault.DELAY_REQUEST);

        assertThatThrownBy(() -> gateway.authorize(id, AMOUNT, "TRY"))
                .isInstanceOf(PaymentOutcomeUnknownException.class).hasMessageContaining("DELAY_REQUEST");
        assertThat(statusOf(id)).isEqualTo("NOT_FOUND");

        chaos.releaseDelayedRequests();

        assertThat(chaos.delayedResponses().getFirst().join())
                .isEqualTo(new Authorization(AuthorizationStatus.SUCCEEDED, null));
        assertThat(statusOf(id)).isEqualTo("SUCCEEDED");
    }

    /**
     * P-03's simulator part: an authorize is delayed on the network, a void reaches the simulator first (tombstone),
     * then the delayed authorize arrives and is refused with {@code VOIDED}. The simulator never authorizes it.
     */
    @Test
    void aDelayedAuthorizeAfterAVoidIsRefusedByTheTombstone() {
        UUID id = UUID.randomUUID();
        chaos.inject(Fault.DELAY_REQUEST);
        assertThatThrownBy(() -> gateway.authorize(id, AMOUNT, "TRY"))
                .isInstanceOf(PaymentOutcomeUnknownException.class);
        chaos.clear();

        assertThat(gateway.voidAuthorization(id).status()).isEqualTo(VoidStatus.VOIDED);
        chaos.releaseDelayedRequests();

        assertThat(chaos.delayedResponses().getFirst().join())
                .isEqualTo(new Authorization(AuthorizationStatus.VOIDED, null));
        assertThat(statusOf(id)).isEqualTo("VOIDED");
        assertThat(jdbcClient.sql("""
                        SELECT amount IS NULL AND authorize_calls = 1
                          FROM payment_simulator.simulated_payments WHERE payment_attempt_id = :id
                        """).param("id", id).query(Boolean.class).single()).isTrue();
    }

    /**
     * O-11, simulator part: the caller's correlation ID is in the MDC of the thread that runs the simulator (the
     * in-process {@code X-Correlation-ID}), and only there for that request: the caller's MDC is untouched.
     */
    @Test
    void theCorrelationIdTravelsWithTheRequest(CapturedOutput output) {
        UUID id = UUID.randomUUID();
        MDC.put(CorrelationId.MDC_KEY, "corr-gateway");

        gateway.authorize(id, AMOUNT, "TRY");

        assertThat(output.getAll()).containsPattern("\\[corr-gateway\\] .*Simulator authorize " + id
                + " -> SUCCEEDED");
        assertThat(MDC.get(CorrelationId.MDC_KEY)).isEqualTo("corr-gateway");
    }

    private String statusOf(UUID id) {
        return jdbcClient.sql("SELECT status FROM payment_simulator.simulated_payments WHERE payment_attempt_id = :id")
                .param("id", id).query(String.class).optional().orElse("NOT_FOUND");
    }
}
