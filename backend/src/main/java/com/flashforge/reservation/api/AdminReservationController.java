package com.flashforge.reservation.api;

import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.flashforge.reservation.application.AdminReservationQueries;
import com.flashforge.reservation.application.AdminReservationView;
import com.flashforge.reservation.domain.ReservationStatus;
import com.flashforge.shared.openapi.ListQuery;
import com.flashforge.shared.query.PageView;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;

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
    @ListQuery(definedBy = AdminReservationQueries.class)
    @Parameter(name = "status", in = ParameterIn.QUERY, schema = @Schema(implementation = ReservationStatus.class))
    @Parameter(name = "customerId", in = ParameterIn.QUERY, schema = @Schema(type = "string", format = "uuid"))
    @Parameter(name = "campaignId", in = ParameterIn.QUERY, schema = @Schema(type = "string", format = "uuid"))
    @Parameter(name = "productId", in = ParameterIn.QUERY, schema = @Schema(type = "string", format = "uuid"))
    @Parameter(name = "createdFrom", in = ParameterIn.QUERY, description = "Inclusive.",
            schema = @Schema(type = "string", format = "date-time"))
    @Parameter(name = "createdTo", in = ParameterIn.QUERY, description = "Exclusive; not before createdFrom.",
            schema = @Schema(type = "string", format = "date-time"))
    PageView<AdminReservationView> list(@RequestParam MultiValueMap<String, String> query) {
        return queries.list(query);
    }
}
