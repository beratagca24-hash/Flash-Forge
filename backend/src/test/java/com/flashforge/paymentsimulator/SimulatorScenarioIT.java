package com.flashforge.paymentsimulator;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.flashforge.payment.PaymentTestSupport;
import com.flashforge.paymentsimulator.PaymentSimulator.Scenario;
import com.flashforge.support.ApiClient;

/**
 * {@code PUT /admin/simulator/default-scenario} ({@code ApiSpecification.md} §5): an Admin switches how new payments
 * are decided; nobody else can, invalid input changes nothing, and the endpoint exists only in the {@code demo} and
 * {@code test} profiles.
 */
class SimulatorScenarioIT extends PaymentTestSupport {

    private static final String PATH = "/api/v1/admin/simulator/default-scenario";
    private static final String PASSWORD = "scenario-test-password";

    @LocalServerPort
    private int port;

    private ApiClient client;

    @BeforeEach
    void openClient() {
        client = new ApiClient(port);
    }

    @AfterEach
    void closeClient() {
        client.close();
    }

    @ParameterizedTest
    @CsvSource({"FAIL,FAILED", "HOLD,UNKNOWN", "SUCCEED,SUCCEEDED"})
    void theScenarioDecidesPaymentsMadeFromNowOn(Scenario scenario, String paymentStatus) {
        logInAs("ADMIN");

        HttpResponse<String> response = client.put(PATH, "{\"scenario\":\"" + scenario + "\"}");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("{\"scenario\":\"" + scenario + "\"}");
        PendingOrder order = pendingOrder(1);
        runRound(applicationDispatcher);
        assertThat(attempt(order.attemptId())).containsEntry("status", paymentStatus);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"scenario\":null}", "{\"scenario\":\"MAYBE\"}", "{\"scenario\":\"hold\"}",
            "{\"scenario\":2}", "{\"scenario\":\"2\"}", "[]", ""})
    void anInvalidScenarioIsRejectedAndChangesNothing(String body) {
        logInAs("ADMIN");

        HttpResponse<String> response = client.put(PATH, body);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        assertThat(response.body()).contains("\"code\":\"VALIDATION_FAILED\"");
        assertThat(simulator.defaultScenario()).isEqualTo(Scenario.SUCCEED);
    }

    @Test
    void onlyAnAdminWithACsrfTokenMayChangeTheScenario() {
        String body = "{\"scenario\":\"FAIL\"}";
        client.get("/api/v1/auth/csrf");
        assertThat(client.put(PATH, body).statusCode()).isEqualTo(401);

        logInAs("CUSTOMER");
        HttpResponse<String> asCustomer = client.put(PATH, body);
        assertThat(asCustomer.statusCode()).isEqualTo(403);
        assertThat(asCustomer.body()).contains("\"code\":\"ACCESS_DENIED\"");

        logInAs("ADMIN");
        HttpResponse<String> withoutCsrf = client.putWithoutCsrf(PATH, body);
        assertThat(withoutCsrf.statusCode()).isEqualTo(403);
        assertThat(withoutCsrf.body()).contains("\"code\":\"CSRF_TOKEN_INVALID\"");

        assertThat(simulator.defaultScenario()).isEqualTo(Scenario.SUCCEED);
    }

    @ParameterizedTest
    @CsvSource({"'',false", "prod,false", "api-docs,false", "demo,true", "test,true", "'demo,prod',false",
            "'test,prod',false"})
    void theEndpointExistsOnlyInTheDemoAndTestProfiles(String profiles, boolean expected) {
        new ApplicationContextRunner()
                .withPropertyValues("spring.profiles.active=" + profiles)
                .withBean(PaymentSimulator.class, () -> simulator)
                .withUserConfiguration(SimulatorScenarioController.class)
                .run(context -> assertThat(context.getBeansOfType(SimulatorScenarioController.class))
                        .hasSize(expected ? 1 : 0));
    }

    private void logInAs(String role) {
        String email = role.toLowerCase(java.util.Locale.ROOT) + "@example.test";
        testData.createUser(email, role, PASSWORD);
        client.login(email, PASSWORD);
    }
}
