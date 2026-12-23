package com.flashforge.inventory.application;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.flashforge.identity.application.CurrentUser;
import com.flashforge.inventory.domain.AdjustmentRequest;
import com.flashforge.inventory.domain.InventoryAdjustmentConflictException;
import com.flashforge.inventory.domain.ProductInventoryNotFoundException;
import com.flashforge.inventory.domain.StockLevel;
import com.flashforge.inventory.infrastructure.InventoryRepository;
import com.flashforge.operations.application.AuditLog;
import com.flashforge.outbox.application.OutboxWriter;
import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.shared.idempotency.IdempotencyKey;
import com.flashforge.shared.idempotency.IdempotencyScope;
import com.flashforge.shared.idempotency.IdempotentCommandExecutor;
import com.flashforge.shared.idempotency.IdempotentRequest;
import com.flashforge.shared.idempotency.IdempotentResult;

import tools.jackson.databind.json.JsonMapper;

/**
 * The Admin stock adjustment (INV-003, {@code ApiSpecification.md} §5, {@code Architecture.md} §8).
 *
 * <p>One READ COMMITTED transaction, opened by {@link IdempotentCommandExecutor} (ADR-007), in this order:
 * idempotency claim → conditional inventory UPDATE ({@code on_hand + delta >= reserved}) → {@code InventoryAdjusted}
 * outbox event → {@code INVENTORY_ADJUSTED} audit entry → idempotency response. Existing rows are locked in the order
 * of §8, {@code idempotency_records} → {@code inventory}; the event and the audit entry are new rows. An adjustment
 * the guard refuses ({@code 409 INVENTORY_ADJUSTMENT_CONFLICT}) or an unknown product ({@code 404
 * PRODUCT_NOT_FOUND}) rolls everything back, the claim included: no stock change, no event, no audit entry, no
 * idempotency record. A replayed response runs none of it, so a key adjusts the stock at most once.
 *
 * <p>Call it outside a transaction, through {@link com.flashforge.shared.transaction.TransientDbRetryExecutor}.
 */
@Service
public class InventoryAdjustment {

    static final String AUDIT_ACTION = "INVENTORY_ADJUSTED";
    static final String AUDIT_ENTITY_TYPE = "INVENTORY";

    private static final Logger log = LoggerFactory.getLogger(InventoryAdjustment.class);

    private final IdempotentCommandExecutor idempotentCommands;
    private final CurrentUser currentUser;
    private final InventoryRepository inventory;
    private final OutboxWriter outbox;
    private final AuditLog auditLog;
    private final JsonMapper jsonMapper;

    public InventoryAdjustment(IdempotentCommandExecutor idempotentCommands, CurrentUser currentUser,
            InventoryRepository inventory, OutboxWriter outbox, AuditLog auditLog, JsonMapper jsonMapper) {
        this.idempotentCommands = idempotentCommands;
        this.currentUser = currentUser;
        this.inventory = inventory;
        this.outbox = outbox;
        this.auditLog = auditLog;
        this.jsonMapper = jsonMapper;
    }

    /**
     * Adjusts the product's on-hand stock by {@code delta} for the logged-in Admin. The request is validated before
     * the key is claimed, so an invalid request touches no record.
     *
     * @return the adjustment ({@code 200}), or the stored response of an earlier request with the same key
     * @throws com.flashforge.shared.error.InvalidRequestException if the body breaks a rule
     * @throws ProductInventoryNotFoundException if the product does not exist
     * @throws InventoryAdjustmentConflictException if the stock would drop below the reserved quantity
     * @throws com.flashforge.shared.idempotency.IdempotencyKeyReusedException if the key holds another request
     */
    public IdempotentResult<InventoryAdjustmentView> adjust(IdempotencyKey key, UUID productId, Integer delta,
            String reason) {
        AdjustmentRequest request = AdjustmentRequest.of(productId, delta, reason);
        UUID actorId = currentUser.require().id();
        IdempotentRequest command = new IdempotentRequest(IdempotencyScope.ADJUST_INVENTORY, actorId, key,
                canonicalForm(request));
        return idempotentCommands.execute(command, HttpStatus.OK, InventoryAdjustmentView.class,
                () -> apply(actorId, request));
    }

    /** Runs inside the executor's transaction, after the claim. */
    private InventoryAdjustmentView apply(UUID actorId, AdjustmentRequest request) {
        UUID productId = request.productId();
        int delta = request.delta();
        StockLevel stock = inventory.tryAdjust(productId, delta).orElseThrow(() -> {
            // Zero rows: tell an unknown product apart from the guard. Inventory rows are never deleted.
            if (!inventory.exists(productId)) {
                return new ProductInventoryNotFoundException(productId);
            }
            return new InventoryAdjustmentConflictException(productId, delta);
        });

        outbox.append(OutboxEventType.INVENTORY_ADJUSTED, productId,
                new InventoryAdjustedPayload(productId, delta, request.reason(), actorId));
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("delta", delta);
        metadata.put("previousOnHand", stock.onHand() - delta);
        metadata.put("onHand", stock.onHand());
        metadata.put("reserved", stock.reserved());
        auditLog.record(actorId, AUDIT_ACTION, AUDIT_ENTITY_TYPE, productId, request.reason(),
                jsonMapper.writeValueAsString(metadata));
        // The reason is free text; it is kept in the audit log and the event, not in the log.
        log.info("Inventory of product {} adjusted by {} by Admin {}: on hand {}, reserved {}", productId, delta,
                actorId, stock.onHand(), stock.reserved());

        return new InventoryAdjustmentView(productId, delta, request.reason(), stock.onHand(), stock.reserved(),
                stock.available(), stock.updatedAt());
    }

    /**
     * The request content in a fixed form for the idempotency hash (ADR-007): the path's product ID, the delta and
     * the stripped reason, in this order, as JSON (so the reason is escaped). Field order and whitespace of the body
     * do not change it.
     */
    private String canonicalForm(AdjustmentRequest request) {
        Map<String, Object> canonical = new LinkedHashMap<>();
        canonical.put("productId", request.productId().toString());
        canonical.put("delta", request.delta());
        canonical.put("reason", request.reason());
        return jsonMapper.writeValueAsString(canonical);
    }
}
