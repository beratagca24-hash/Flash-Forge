package com.flashforge.order.api;

import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.flashforge.order.application.AdminOrderQueries;
import com.flashforge.order.application.AdminOrderView;
import com.flashforge.order.domain.OrderStatus;
import com.flashforge.shared.openapi.ListQuery;
import com.flashforge.shared.query.PageView;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;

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
    @ListQuery(definedBy = AdminOrderQueries.class)
    @Parameter(name = "status", in = ParameterIn.QUERY, schema = @Schema(implementation = OrderStatus.class))
    @Parameter(name = "customerId", in = ParameterIn.QUERY, schema = @Schema(type = "string", format = "uuid"))
    @Parameter(name = "reservationId", in = ParameterIn.QUERY, schema = @Schema(type = "string", format = "uuid"))
    @Parameter(name = "createdFrom", in = ParameterIn.QUERY, description = "Inclusive.",
            schema = @Schema(type = "string", format = "date-time"))
    @Parameter(name = "createdTo", in = ParameterIn.QUERY, description = "Exclusive; not before createdFrom.",
            schema = @Schema(type = "string", format = "date-time"))
    PageView<AdminOrderView> list(@RequestParam MultiValueMap<String, String> query) {
        return queries.list(query);
    }
}
