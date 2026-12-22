package com.flashforge.paymentsimulator;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import com.flashforge.paymentsimulator.PaymentSimulator.Scenario;

/**
 * {@code flashforge.payment.simulator.*}: the payment simulator (PAY-001, ADR-008). The client timeout of the
 * gateway is {@code flashforge.payment.gateway.timeout} (payment module). Checked when the properties are bound.
 *
 * @param defaultScenario how an attempt without a {@code scenario_overrides} row is decided; default
 *     {@code SUCCEED}
 * @param defaultFailureCode the decline code of a {@code FAIL} that names none; 1–64 characters, default
 *     {@code CARD_DECLINED}
 * @param latency the simulated network delay before a request reaches the simulator; zero or positive, default 0
 * @param clientThreads how many gateway calls run at once; 1–32, default 4. Calls beyond that wait in the queue
 * @param clientQueueCapacity how many gateway calls may wait for a thread; at least 1, default 64. A call that
 *     finds the queue full is not sent ({@code PaymentRequestNotSentException})
 */
@ConfigurationProperties("flashforge.payment.simulator")
public record PaymentSimulatorProperties(@DefaultValue("SUCCEED") Scenario defaultScenario,
        @DefaultValue("CARD_DECLINED") String defaultFailureCode, @DefaultValue("0ms") Duration latency,
        @DefaultValue("4") int clientThreads, @DefaultValue("64") int clientQueueCapacity) {

    public PaymentSimulatorProperties {
        if (defaultScenario == null) {
            throw new IllegalArgumentException("flashforge.payment.simulator.default-scenario is required");
        }
        if (defaultFailureCode == null || defaultFailureCode.isBlank() || defaultFailureCode.length() > 64) {
            throw new IllegalArgumentException("flashforge.payment.simulator.default-failure-code must have 1-64"
                    + " characters, was " + defaultFailureCode);
        }
        if (latency == null || latency.isNegative()) {
            throw new IllegalArgumentException(
                    "flashforge.payment.simulator.latency must not be negative, was " + latency);
        }
        if (clientThreads < 1 || clientThreads > 32) {
            throw new IllegalArgumentException(
                    "flashforge.payment.simulator.client-threads must be 1-32, was " + clientThreads);
        }
        if (clientQueueCapacity < 1) {
            throw new IllegalArgumentException("flashforge.payment.simulator.client-queue-capacity must be at least"
                    + " 1, was " + clientQueueCapacity);
        }
    }
}
