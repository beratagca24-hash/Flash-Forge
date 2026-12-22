package com.flashforge.reservation.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.flashforge.campaign.application.CampaignOffers;
import com.flashforge.campaign.application.CustomerCampaignQuotas;
import com.flashforge.campaign.domain.CampaignNotFoundException;
import com.flashforge.campaign.domain.SaleTerms;
import com.flashforge.catalog.application.ProductCatalog;
import com.flashforge.catalog.domain.ProductNotFoundException;
import com.flashforge.catalog.domain.ProductSummary;
import com.flashforge.identity.application.CurrentUser;
import com.flashforge.inventory.application.InventoryService;
import com.flashforge.outbox.application.OutboxWriter;
import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.reservation.domain.CampaignNotActiveException;
import com.flashforge.reservation.domain.ProductNotInCampaignException;
import com.flashforge.reservation.domain.ReservationRequest;
import com.flashforge.reservation.domain.ReservationStatus;
import com.flashforge.reservation.infrastructure.ReservationRepository;
import com.flashforge.shared.correlation.CorrelationId;
import com.flashforge.shared.idempotency.IdempotencyKey;
import com.flashforge.shared.idempotency.IdempotencyScope;
import com.flashforge.shared.idempotency.IdempotentCommandExecutor;
import com.flashforge.shared.idempotency.IdempotentRequest;
import com.flashforge.shared.idempotency.IdempotentResult;

/**
 * Creating a reservation: transition T1 of {@code Architecture.md} §6.0 (RES-001).
 *
 * <p>One READ COMMITTED transaction, opened by {@link IdempotentCommandExecutor} (ADR-007), in this order:
 * idempotency claim → campaign and product guard (no locks) → per-customer quota upsert (CAM-003) → conditional
 * stock update → reservation and item insert → {@code ReservationCreated} outbox event (OUT-001) → idempotency
 * response. Existing rows are locked in the order of {@code Architecture.md} §8: {@code idempotency_records} →
 * {@code customer_campaign_quotas} → {@code inventory}; the event is a new row. Any failure rolls everything back,
 * the claim, the quota and the event included; a replayed response runs none of it, so it never counts twice.
 *
 * <p>Call it outside a transaction, through {@link com.flashforge.shared.transaction.TransientDbRetryExecutor}.
 */
@Service
public class ReservationCreation {

    private final IdempotentCommandExecutor idempotentCommands;
    private final CurrentUser currentUser;
    private final CampaignOffers campaignOffers;
    private final CustomerCampaignQuotas quotas;
    private final ProductCatalog productCatalog;
    private final InventoryService inventory;
    private final ReservationRepository reservations;
    private final ReservationProperties properties;
    private final OutboxWriter outbox;

    public ReservationCreation(IdempotentCommandExecutor idempotentCommands, CurrentUser currentUser,
            CampaignOffers campaignOffers, CustomerCampaignQuotas quotas, ProductCatalog productCatalog,
            InventoryService inventory, ReservationRepository reservations, ReservationProperties properties,
            OutboxWriter outbox) {
        this.idempotentCommands = idempotentCommands;
        this.currentUser = currentUser;
        this.campaignOffers = campaignOffers;
        this.quotas = quotas;
        this.productCatalog = productCatalog;
        this.inventory = inventory;
        this.reservations = reservations;
        this.properties = properties;
        this.outbox = outbox;
    }

    /**
     * The customer is the logged-in user; a customer ID sent by the client is never used (ADR-012).
     *
     * @return the new reservation ({@code 201}), or the stored response of an earlier request with the same key
     * @throws com.flashforge.shared.error.InvalidRequestException if the request breaks a validation rule
     * @throws com.flashforge.shared.error.BusinessException for a failed guard, in the order of
     *     {@code ApiSpecification.md} §4.5, or a reused key
     */
    public IdempotentResult<ReservationView> create(IdempotencyKey key, UUID campaignId,
            List<ReservationRequest.Line> items) {
        ReservationRequest request = ReservationRequest.of(campaignId, items, properties.maxQuantity());
        UUID customerId = currentUser.require().id();
        IdempotentRequest command = new IdempotentRequest(IdempotencyScope.CREATE_RESERVATION, customerId, key,
                request.canonicalForm());
        return idempotentCommands.execute(command, HttpStatus.CREATED, ReservationView.class,
                () -> reserve(customerId, request));
    }

    /** Runs inside the executor's transaction, after the claim. */
    private ReservationView reserve(UUID customerId, ReservationRequest request) {
        UUID campaignId = request.campaignId();
        UUID productId = request.productId();

        // Guard order: ApiSpecification.md §4.5. A draft campaign does not exist for customers.
        SaleTerms terms = campaignOffers.saleTerms(campaignId, productId)
                .filter(found -> !found.draft())
                .orElseThrow(() -> new CampaignNotFoundException(campaignId));
        ProductSummary product = productCatalog.find(productId)
                .orElseThrow(() -> new ProductNotFoundException(productId));
        if (!terms.openForReservation()) {
            throw new CampaignNotActiveException(campaignId);
        }
        if (!terms.includesProduct() || !product.purchasable()) {
            throw new ProductNotInCampaignException(campaignId, productId);
        }

        // The quota row is locked before the inventory row (lock order §8), so the limit is checked before the
        // stock: CUSTOMER_LIMIT_EXCEEDED comes before INSUFFICIENT_STOCK (ApiSpecification.md §4.5).
        quotas.hold(campaignId, productId, customerId, request.quantity(), terms.maxQuantityPerCustomer());
        inventory.reserve(productId, request.quantity());

        UUID reservationId = UUID.randomUUID();
        BigDecimal unitPrice = terms.salePrice();
        Instant expiresAt = reservations.insertActive(reservationId, customerId, campaignId, properties.ttl(),
                MDC.get(CorrelationId.MDC_KEY));
        reservations.insertItem(UUID.randomUUID(), reservationId, productId, request.quantity(), unitPrice,
                product.currency());
        outbox.append(OutboxEventType.RESERVATION_CREATED, reservationId,
                new ReservationCreatedPayload(reservationId, campaignId, productId, request.quantity(), expiresAt));

        return new ReservationView(reservationId, campaignId, ReservationStatus.ACTIVE, expiresAt, null,
                List.of(new ReservationView.Item(productId, request.quantity(), unitPrice, product.currency())));
    }
}
