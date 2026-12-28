package com.flashforge.operations.api;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.flashforge.operations.application.OperationsSummaryQueries;
import com.flashforge.operations.application.OperationsSummaryView;

/** {@code GET /admin/operations/summary} ({@code ApiSpecification.md} §5.6): {@code ADMIN} only (SEC-002). */
@RestController
@RequestMapping("/api/v1/admin/operations")
class AdminOperationsController {

    private final OperationsSummaryQueries queries;

    AdminOperationsController(OperationsSummaryQueries queries) {
        this.queries = queries;
    }

    /** {@code 200} with the number of records in each status and the overdue payments, from one snapshot. */
    @GetMapping("/summary")
    OperationsSummaryView summary() {
        return queries.summary();
    }
}
