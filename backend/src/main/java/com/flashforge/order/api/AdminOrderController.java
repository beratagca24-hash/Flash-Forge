package com.flashforge.order.api;

import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.flashforge.order.application.AdminOrderQueries;
import com.flashforge.order.application.AdminOrderView;
import com.flashforge.shared.query.PageView;

/** {@code GET /admin/orders} ({@code ApiSpecification.md} §5.5, OPS-001): {@code ADMIN} only (SEC-002). */
@RestController
@RequestMapping("/api/v1/admin/orders")
class AdminOrderController {

    private final AdminOrderQueries queries;

    AdminOrderController(AdminOrderQueries queries) {
        this.queries = queries;
    }

    /** {@code 200} with one page; filters {@code status}, entity IDs and a creation time range. */
    @GetMapping
    PageView<AdminOrderView> list(@RequestParam MultiValueMap<String, String> query) {
        return queries.list(query);
    }
}
