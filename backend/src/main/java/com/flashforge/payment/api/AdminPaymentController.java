package com.flashforge.payment.api;

import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.flashforge.payment.application.AdminPaymentQueries;
import com.flashforge.payment.application.AdminPaymentView;
import com.flashforge.shared.query.PageView;

/**
 * Payment endpoints of the admin API ({@code ApiSpecification.md} §5, §5.5): {@code ADMIN} only (SEC-002). The
 * manual reconciliation ({@code POST /admin/payments/{id}/reconcile}) is OPS-005.
 */
@RestController
@RequestMapping("/api/v1/admin/payments")
class AdminPaymentController {

    private final AdminPaymentQueries queries;

    AdminPaymentController(AdminPaymentQueries queries) {
        this.queries = queries;
    }

    /** {@code 200} with one page of payment attempts; filters {@code status}, {@code orderId}, creation time range. */
    @GetMapping
    PageView<AdminPaymentView> list(@RequestParam MultiValueMap<String, String> query) {
        return queries.list(query);
    }
}
