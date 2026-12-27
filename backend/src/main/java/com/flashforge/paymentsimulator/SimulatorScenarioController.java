package com.flashforge.paymentsimulator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.flashforge.paymentsimulator.PaymentSimulator.Scenario;
import com.flashforge.shared.error.InvalidRequestException;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Switches how the payment simulator decides new payments ({@code ApiSpecification.md} §5), for the demo and the
 * browser tests. It exists only in the {@code demo} and {@code test} profiles, and never together with
 * {@code prod}. As every path below {@code /api/v1/admin}, it requires the {@code ADMIN} role and the CSRF token
 * (SEC-002). The scenario is kept in memory: a restart returns to
 * {@code flashforge.payment.simulator.default-scenario}.
 */
@RestController
@RequestMapping("/api/v1/admin/simulator")
@Profile("(demo | test) & !prod")
class SimulatorScenarioController {

    private static final Logger log = LoggerFactory.getLogger(SimulatorScenarioController.class);

    private final PaymentSimulator simulator;

    SimulatorScenarioController(PaymentSimulator simulator) {
        this.simulator = simulator;
    }

    /** {@code 200} with the scenario now in force. Payments the simulator already knows keep their decision. */
    @PutMapping("/default-scenario")
    DefaultScenario setDefaultScenario(@RequestBody DefaultScenario request) {
        if (request.scenario() == null) {
            throw new InvalidRequestException("scenario is required: SUCCEED, FAIL or HOLD");
        }
        simulator.setDefaultScenario(request.scenario());
        log.info("Simulator default scenario set to {}", request.scenario());
        return new DefaultScenario(simulator.defaultScenario());
    }

    @Schema(name = "SimulatorDefaultScenario")
    record DefaultScenario(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "SUCCEED: paid; FAIL: declined; HOLD: "
                    + "no answer, the payment becomes UNKNOWN.") Scenario scenario) {
    }
}
