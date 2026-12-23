package com.flashforge.reservation.api;

import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.flashforge.reservation.application.AdminReservationQueries;
import com.flashforge.reservation.application.AdminReservationView;
import com.flashforge.shared.query.PageView;

/** {@code GET /admin/reservations} ({@code ApiSpecification.md} §5.5, OPS-001): {@code ADMIN} only (SEC-002). */
@RestController
@RequestMapping("/api/v1/admin/reservations")
class AdminReservationController {

    private final AdminReservationQueries queries;

    AdminReservationController(AdminReservationQueries queries) {
        this.queries = queries;
    }

    /** {@code 200} with one page; filters {@code status}, entity IDs and a creation time range. */
    @GetMapping
    PageView<AdminReservationView> list(@RequestParam MultiValueMap<String, String> query) {
        return queries.list(query);
    }
}
