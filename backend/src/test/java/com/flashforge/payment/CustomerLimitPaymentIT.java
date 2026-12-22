package com.flashforge.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.flashforge.paymentsimulator.PaymentSimulator;
import com.flashforge.support.ApiClient;

/**
 * CAM-003 and the payment outcomes, over the whole chain: reservation and order requests (T1, T2) of a customer with
 * a per-customer limit, then the dispatcher's round applies the outcome. Q-02 for T5 ({@code FAILED}) and T7
 * ({@code VOIDED}): the released reservation gives its quota back and the customer can reserve again. Q-03 for T4
 * ({@code SUCCEEDED}): the confirmed purchase keeps counting, so the limit stays used up. Invariants 1–6 of
 * {@code Architecture.md} §6.0 hold after every outcome.
 */
class CustomerLimitPaymentIT extends PaymentTestSupport {

    private static final String PASSWORD = "customer-test-password";
    private static final int LIMIT = 2;

    @LocalServerPort
    private int port;

    private UUID customerId;
    private ApiClient customer;
    private UUID productId;
    private UUID campaignId;

    @BeforeEach
    void setUp() {
        customerId = testData.createUser("limited@example.test", "CUSTOMER", PASSWORD);
        customer = new ApiClient(port).login("limited@example.test", PASSWORD);
        productId = testData.createProductWithStock(STOCK);
        campaignId = testData.createActiveCampaign(productId, UNIT_PRICE);
        testData.setCustomerLimit(campaignId, productId, LIMIT);
    }

    @AfterEach
    void closeClient() {
        customer.close();
    }

    /** Q-02 for T5: a failed payment releases the reservation, and with it the quota. */
    @Test
    void q02AFailedPaymentGivesTheQuotaBack() {
        simulator.setDefaultScenario(PaymentSimulator.Scenario.FAIL);
        UUID attemptId = orderUpToTheLimit("t5");

        runRound(applicationDispatcher);

        assertThat(attemptStatus(attemptId)).isEqualTo("FAILED");
        assertQuotaGivenBack();
    }

    /** Q-02 for T7: a payment voided at the provider releases the reservation, and with it the quota. */
    @Test
    void q02AVoidedPaymentGivesTheQuotaBack() {
        UUID attemptId = orderUpToTheLimit("t7");
        simulator.voidPayment(attemptId);

        runRound(applicationDispatcher);

        assertThat(attemptStatus(attemptId)).isEqualTo("VOIDED");
        assertQuotaGivenBack();
    }

    /** Q-03 for T4: a confirmed purchase keeps its quota; the stock is sold, the limit stays used up. */
    @Test
    void q03AConfirmedPurchaseKeepsItsQuota() {
        UUID attemptId = orderUpToTheLimit("t4");

        runRound(applicationDispatcher);

        assertThat(attemptStatus(attemptId)).isEqualTo("SUCCEEDED");
        assertThat(quota()).isEqualTo(LIMIT);
        assertThat(stock(productId).onHand()).isEqualTo(STOCK - LIMIT);
        assertThat(stock(productId).reserved()).isZero();
        assertProblem(reserve("key-after-t4", 1), 409, "CUSTOMER_LIMIT_EXCEEDED");
        invariantAssertions.assertAllStateInvariants();
    }

    /** Reserves the whole limit, orders it and returns the order's payment attempt (not dispatched yet). */
    private UUID orderUpToTheLimit(String name) {
        HttpResponse<String> reservation = reserve("key-reservation-" + name, LIMIT);
        assertThat(reservation.statusCode()).as(reservation.body()).isEqualTo(201);
        assertProblem(reserve("key-refused-" + name, 1), 409, "CUSTOMER_LIMIT_EXCEEDED");
        String reservationId = jsonMapper.readTree(reservation.body()).get("reservationId").asString();
        HttpResponse<String> order = customer.post("/api/v1/orders", "{\"reservationId\":\"" + reservationId + "\"}",
                "Idempotency-Key", "key-order-" + name);
        assertThat(order.statusCode()).as(order.body()).isEqualTo(201);
        assertThat(quota()).as("T2 does not change the quota").isEqualTo(LIMIT);
        UUID orderId = UUID.fromString(jsonMapper.readTree(order.body()).get("orderId").asString());
        return jdbcClient.sql("SELECT id FROM payment_attempts WHERE order_id = :id").param("id", orderId)
                .query(UUID.class).single();
    }

    private void assertQuotaGivenBack() {
        assertThat(quota()).isZero();
        assertThat(stock(productId).reserved()).isZero();
        invariantAssertions.assertAllStateInvariants();

        assertThat(reserve("key-again", LIMIT).statusCode()).isEqualTo(201);
        assertThat(quota()).isEqualTo(LIMIT);
        invariantAssertions.assertAllStateInvariants();
    }

    private HttpResponse<String> reserve(String key, int quantity) {
        return customer.post("/api/v1/reservations", "{\"campaignId\":\"" + campaignId + "\",\"items\":[{\"productId\":\""
                + productId + "\",\"quantity\":" + quantity + "}]}", "Idempotency-Key", key);
    }

    private long quota() {
        return invariantAssertions.quotaHeld(campaignId, productId, customerId);
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.body()).contains("\"code\":\"" + code + "\"");
    }
}
