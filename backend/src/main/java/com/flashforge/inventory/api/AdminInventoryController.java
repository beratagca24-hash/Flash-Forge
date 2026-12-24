package com.flashforge.inventory.api;

import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.flashforge.inventory.application.InventoryAdjustment;
import com.flashforge.inventory.application.InventoryAdjustmentView;
import com.flashforge.inventory.application.InventoryQueries;
import com.flashforge.inventory.application.InventoryView;
import com.flashforge.shared.error.ErrorCode;
import com.flashforge.shared.idempotency.IdempotencyKey;
import com.flashforge.shared.idempotency.IdempotentResult;
import com.flashforge.shared.openapi.ApiErrors;
import com.flashforge.shared.openapi.ListQuery;
import com.flashforge.shared.query.PageView;
import com.flashforge.shared.transaction.TransientDbRetryExecutor;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Inventory endpoints of the admin API ({@code ApiSpecification.md} §5): the stock list (INV-001, OPS-001) and the
 * stock adjustment (INV-003). {@code /api/v1/admin/**} requires the {@code ADMIN} role and, for a state change, the
 * CSRF token (SEC-002).
 */
@RestController
@RequestMapping("/api/v1/admin/inventory")
class AdminInventoryController {

    private final InventoryQueries queries;
    private final InventoryAdjustment adjustment;
    private final TransientDbRetryExecutor retryExecutor;

    AdminInventoryController(InventoryQueries queries, InventoryAdjustment adjustment,
            TransientDbRetryExecutor retryExecutor) {
        this.queries = queries;
        this.adjustment = adjustment;
        this.retryExecutor = retryExecutor;
    }

    /** {@code 200} with one page of the stock list; filter {@code productId} ({@code ApiSpecification.md} §5.5). */
    @GetMapping
    @ListQuery(definedBy = InventoryQueries.class)
    @Parameter(name = "productId", in = ParameterIn.QUERY, schema = @Schema(type = "string", format = "uuid"))
    PageView<InventoryView> list(@RequestParam MultiValueMap<String, String> query) {
        return queries.list(query);
    }

    /**
     * {@code 200} with the adjustment and the stock after it, also for a replay ({@code Idempotent-Replayed:
     * true}). The Admin is the logged-in user; there is no actor field in the body.
     */
    @PostMapping("/{productId}/adjustments")
    @ApiErrors({ErrorCode.PRODUCT_NOT_FOUND, ErrorCode.INVENTORY_ADJUSTMENT_CONFLICT})
    ResponseEntity<InventoryAdjustmentView> adjust(@PathVariable UUID productId,
            @RequestHeader(name = IdempotencyKey.HEADER, required = false) String idempotencyKey,
            @RequestBody AdjustmentBody body) {
        IdempotencyKey key = IdempotencyKey.parse(idempotencyKey);
        IdempotentResult<InventoryAdjustmentView> result =
                retryExecutor.call(() -> adjustment.adjust(key, productId, body.delta(), body.reason()));
        ResponseEntity.BodyBuilder response = ResponseEntity.status(result.status());
        if (result.replayed()) {
            response.header(IdempotentResult.REPLAYED_HEADER, "true");
        }
        return response.body(result.body());
    }

    /** {@code delta} is a JSON integer (no {@code 1.5}, {@code "2"}); fields not listed here are ignored. */
    record AdjustmentBody(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "int32", description = "A non-zero JSON "
                    + "integer; negative lowers on hand, never below reserved.") Integer delta,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minLength = 1, maxLength = 500,
                    description = "Trimmed before the length check; stored in the audit log.") String reason) {
    }
}
