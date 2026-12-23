package com.flashforge.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.flashforge.payment.application.PaymentGauges;
import com.flashforge.payment.infrastructure.PaymentAttemptListRepository;
import com.flashforge.payment.infrastructure.PaymentAttemptListRepository.Filter;
import com.flashforge.paymentsimulator.PaymentSimulator.Scenario;
import com.flashforge.shared.metrics.GaugeRefreshWorker;
import com.flashforge.shared.query.SortOrder;
import com.flashforge.support.ApiClient;
import com.flashforge.support.WorkerThread;

import io.micrometer.core.instrument.Gauge;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * OPS-005 ({@code Architecture.md} §6.10, §13): the overdue list {@code GET /admin/payments?overdue=true} and the
 * overdue gauges. Overdue is {@code status = 'UNKNOWN' AND reconcile_deadline_at < clock}: an attempt exactly at
 * its deadline is not overdue yet, a decided attempt whose deadline passed never is. Times are set relative to the
 * database clock (ADR-009); gauge refreshes run on a worker scheduler thread as the scheduled worker does.
 */
class OverduePaymentsIT extends ReconciliationTestSupport {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PASSWORD = "admin-test-password";
    private static final String PAYMENTS = "/api/v1/admin/payments";

    @LocalServerPort
    private int port;

    @Autowired
    private PaymentAttemptListRepository listRepository;

    @Autowired
    private GaugeRefreshWorker gaugeRefreshWorker;

    @Autowired
    private PaymentGauges paymentGauges;

    private ApiClient admin;

    @BeforeEach
    void logInAsAdmin() {
        testData.createUser("admin@example.test", "ADMIN", PASSWORD);
        admin = new ApiClient(port).login("admin@example.test", PASSWORD);
    }

    @AfterEach
    void closeClient() {
        admin.close();
    }

    /**
     * {@code overdue=true} lists only {@code UNKNOWN} attempts past their deadline, alone or with other filters: not
     * the attempt whose deadline is still ahead, not a decided attempt whose deadline passed, not a {@code PENDING}
     * one. The total agrees with the page.
     */
    @Test
    void theOverdueFilterListsOnlyUnknownAttemptsPastTheirDeadline() {
        PendingOrder decided = unknownOrder(1, true);
        providerDecides(decided, Scenario.SUCCEED);
        assertThat(runReconciliationOf(decided.attemptId())).isEqualTo("SUCCEEDED");
        PendingOrder overdue = unknownOrder(1, true);
        PendingOrder beforeDeadline = unknownOrder(1, false);
        pendingOrder(1);

        assertThat(ids(PAYMENTS + "?overdue=true")).containsExactly(overdue.attemptId());
        assertThat(ids(PAYMENTS + "?status=UNKNOWN&overdue=true")).containsExactly(overdue.attemptId());
        assertThat(ids(PAYMENTS + "?status=SUCCEEDED&overdue=true")).isEmpty();
        assertThat(ids(PAYMENTS + "?overdue=true&orderId=" + beforeDeadline.orderId())).isEmpty();
        assertThat(ids(PAYMENTS + "?status=UNKNOWN")).containsExactlyInAnyOrder(overdue.attemptId(),
                beforeDeadline.attemptId());
        JsonNode page = okPage(admin.get(PAYMENTS + "?overdue=true&size=1"));
        assertThat(page.get("totalElements").asLong()).isEqualTo(1);
        assertThat(page.get("items").get(0).get("status").asString()).isEqualTo("UNKNOWN");
        invariantAssertions.assertAllStateInvariants();
    }

    /**
     * The boundary on the database clock: a deadline that passed a millisecond ago is overdue, one a few seconds
     * ahead is not; and with the instant the query compares with fixed, a deadline equal to it is not overdue (strict
     * {@code <}) while one a microsecond earlier is.
     */
    @Test
    void theDeadlineItselfIsTheBoundary() {
        PendingOrder justPassed = unknownOrder(1, false);
        PendingOrder justAhead = unknownOrder(1, false);
        setDeadline(justPassed.attemptId(), "clock_timestamp() - interval '1 millisecond'");
        setDeadline(justAhead.attemptId(), "clock_timestamp() + interval '5 seconds'");

        assertThat(ids(PAYMENTS + "?overdue=true")).containsExactly(justPassed.attemptId());

        Instant deadline = deadline(justAhead.attemptId());
        assertThat(overdueIds(deadline)).containsExactly(justPassed.attemptId());
        assertThat(overdueIds(deadline.plusNanos(1_000))).containsExactlyInAnyOrder(justPassed.attemptId(),
                justAhead.attemptId());
        assertThat(listRepository.count(overdueFilter(deadline))).isEqualTo(1);
    }

    /**
     * {@code flashforge_payment_reconciliation_overdue} counts the overdue attempts and
     * {@code ..._overdue_oldest_age_seconds} is the time since the oldest deadline passed; both are read from the
     * registry, as {@code /actuator/metrics} reads them, after a refresh, and go back to 0 once the attempts are
     * decided.
     */
    @Test
    void theOverdueGaugesFollowTheOverdueAttempts() {
        PendingOrder recent = unknownOrder(1, true);
        PendingOrder old = unknownOrder(1, true);
        unknownOrder(1, false);
        setDeadline(old.attemptId(), "clock_timestamp() - interval '2 hours'");

        refreshGauges();

        assertThat(gauge("flashforge.payment.reconciliation.overdue")).isEqualTo(2.0);
        assertThat(gauge("flashforge.payment.reconciliation.overdue.oldest.age.seconds"))
                .isBetween(7_200.0, 7_200.0 + 60);
        assertThat(paymentGauges.overdueCount()).isEqualTo(2.0);

        providerVoided(recent);
        providerVoided(old);
        assertThat(runReconciliationOf(recent.attemptId())).isEqualTo("VOIDED");
        assertThat(runReconciliationOf(old.attemptId())).isEqualTo("VOIDED");
        refreshGauges();

        assertThat(gauge("flashforge.payment.reconciliation.overdue")).isZero();
        assertThat(gauge("flashforge.payment.reconciliation.overdue.oldest.age.seconds")).isZero();
        invariantAssertions.assertAllStateInvariants();
    }

    /** A worker round; it also reconciles every other attempt that is due. */
    private String runReconciliationOf(UUID attemptId) {
        makeDue(attemptId);
        runReconciliation(applicationReconciler);
        return attemptStatus(attemptId);
    }

    private void refreshGauges() {
        assertThat(WorkerThread.call(workerTaskScheduler, gaugeRefreshWorker::runOnce)).isPositive();
    }

    private double gauge(String name) {
        Gauge gauge = meterRegistry.find(name).gauge();
        assertThat(gauge).as(name).isNotNull();
        return gauge.value();
    }

    private void setDeadline(UUID attemptId, String expression) {
        int changed = jdbcClient.sql("UPDATE payment_attempts SET reconcile_deadline_at = " + expression
                + " WHERE id = :id AND status = 'UNKNOWN'").param("id", attemptId).update();
        assertThat(changed).isEqualTo(1);
    }

    private Instant deadline(UUID attemptId) {
        return jdbcClient.sql("SELECT reconcile_deadline_at FROM payment_attempts WHERE id = :id")
                .param("id", attemptId).query(OffsetDateTime.class).single().toInstant();
    }

    private List<UUID> overdueIds(Instant overdueAt) {
        return listRepository.findPage(overdueFilter(overdueAt), SortOrder.descending("createdAt"), 100, 0).stream()
                .map(PaymentAttemptListRepository.ListedAttempt::id)
                .toList();
    }

    private static Filter overdueFilter(Instant overdueAt) {
        return new Filter(null, null, null, null, overdueAt);
    }

    private List<UUID> ids(String path) {
        List<UUID> ids = new ArrayList<>();
        okPage(admin.get(path)).get("items")
                .forEach(item -> ids.add(UUID.fromString(item.get("paymentAttemptId").asString())));
        return ids;
    }

    private static JsonNode okPage(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }
}
