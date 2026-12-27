/**
 * Payment simulator (PAY-001, ADR-008): the test double of an external payment provider, running in the same
 * application but as a separate system. Not a domain module ({@code Architecture.md} §4).
 *
 * <ul>
 *   <li>{@code PaymentSimulator}: the provider's state machine, one atomic SQL statement per operation on its own
 *       schema ({@code payment_simulator}) and connection pool; no foreign key to, no object shared with and no
 *       transaction joined with the core.</li>
 *   <li>{@code SimulatorPaymentGateway}: the core's {@code PaymentGateway} on it, with the client timeout.</li>
 *   <li>{@code ChaosPaymentGateway}: network faults in front of the gateway, {@code test} profile only.</li>
 *   <li>{@code SimulatorScenarioController}: lets an Admin choose how new payments are decided, {@code demo} and
 *       {@code test} profiles only.</li>
 * </ul>
 * The core depends only on {@code com.flashforge.payment.application.PaymentGateway}; nothing in the core uses
 * this package.
 */
package com.flashforge.paymentsimulator;
