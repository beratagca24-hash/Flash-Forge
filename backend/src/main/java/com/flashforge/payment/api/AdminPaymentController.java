package com.flashforge.payment.api;

import java.util.UUID;

import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.flashforge.payment.application.AdminPaymentQueries;
import com.flashforge.payment.application.AdminPaymentView;
import com.flashforge.payment.application.ManualReconciliation;
import com.flashforge.payment.application.ManualReconciliation.ManualReconciliationView;
import com.flashforge.shared.query.PageView;

/**
 * Payment endpoints of the admin API ({@code ApiSpecification.md} §5, §5.5): {@code ADMIN} only and, for the
 * manual reconciliation, the CSRF token (SEC-002).
 */
@RestController
@RequestMapping("/api/v1/admin/payments")
class AdminPaymentController {

    private final AdminPaymentQueries queries;
    private final ManualReconciliation manualReconciliation;

    AdminPaymentController(AdminPaymentQueries queries, ManualReconciliation manualReconciliation) {
        this.queries = queries;
        this.manualReconciliation = manualReconciliation;
    }

    /**
     * {@code 200} with one page of payment attempts; filters {@code status}, {@code orderId}, creation time range and
     * {@code overdue=true} (OPS-005).
     */
    @GetMapping
    PageView<AdminPaymentView> list(@RequestParam MultiValueMap<String, String> query) {
        return queries.list(query);
    }

    /**
     * Reconciles an {@code UNKNOWN} attempt now (OPS-005, {@code Architecture.md} §6.10): {@code 200} with the
     * outcome; {@code 404 PAYMENT_NOT_FOUND}, {@code 409 PAYMENT_NOT_RECONCILABLE} or
     * {@code 409 RECONCILIATION_IN_PROGRESS} otherwise. No body and no {@code Idempotency-Key}: repeating it is
     * safe.
     */
    @PostMapping("/{paymentAttemptId}/reconcile")
    ManualReconciliationView reconcile(@PathVariable UUID paymentAttemptId) {
        return manualReconciliation.trigger(paymentAttemptId);
    }
}
