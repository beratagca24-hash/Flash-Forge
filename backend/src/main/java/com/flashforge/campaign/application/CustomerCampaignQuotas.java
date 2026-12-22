package com.flashforge.campaign.application;

import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.flashforge.campaign.domain.CustomerLimitExceededException;
import com.flashforge.campaign.infrastructure.CustomerCampaignQuotaRepository;

/**
 * The per-customer campaign limit (CAM-003, {@code DatabaseDesign.md} §3.13): what a customer holds of a product in
 * a campaign, counted over their {@code ACTIVE}, {@code PAYMENT_PENDING} and {@code CONFIRMED} reservations
 * ({@code Architecture.md} §6.0, invariant 6).
 *
 * <p>Both methods are a part of a reservation transition and run only inside its transaction
 * ({@link Propagation#MANDATORY}): the quota commits or rolls back together with the reservation, its stock and its
 * event. The quota row is locked after the reservation (and the payment rows) and before the inventory row
 * ({@code Architecture.md} §8). The customer is always the reservation's owner — in T1 the logged-in principal —
 * never a value sent by the client.
 */
@Service
public class CustomerCampaignQuotas {

    private final CustomerCampaignQuotaRepository repository;

    public CustomerCampaignQuotas(CustomerCampaignQuotaRepository repository) {
        this.repository = repository;
    }

    /**
     * The quota part of T1: adds {@code quantity} to what the customer holds, refusing it if the total would go
     * above {@code limit}. A row is kept also when there is no limit (CAM-003 decision), so that a limit set later
     * starts from the real holdings.
     *
     * <p>A lowered limit does not take anything away: existing reservations stay, and new ones are refused until
     * the holdings fall below the limit.
     *
     * @param customerId the logged-in customer
     * @param limit the product's per-customer limit in the campaign, as read by T1's campaign guard; {@code null}
     *     means no limit
     * @throws CustomerLimitExceededException if the customer would hold more than {@code limit}; the caller's
     *     transaction rolls back
     * @throws org.springframework.transaction.IllegalTransactionStateException if no transaction is active
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void hold(UUID campaignId, UUID productId, UUID customerId, int quantity, Integer limit) {
        requireArguments(campaignId, productId, customerId, quantity);
        // DatabaseDesign.md §3.13: the INSERT branch of the upsert does not compare with the limit.
        if (limit != null && quantity > limit) {
            throw new CustomerLimitExceededException(campaignId, productId);
        }
        if (!repository.tryHold(campaignId, productId, customerId, quantity, limit)) {
            throw new CustomerLimitExceededException(campaignId, productId);
        }
    }

    /**
     * The quota part of T3, T5 and T7: gives {@code quantity} back once the reservation no longer holds it. The
     * caller has already passed its state gate, so the release must hit exactly one row ({@code Architecture.md}
     * §6.0, implementation rule 3); otherwise the holdings no longer match the reservations (invariant 6), and this
     * method throws so that the caller's whole transaction rolls back, the state change included.
     *
     * @param customerId the reservation's owner
     * @throws IllegalStateException if the customer holds no row or fewer than {@code quantity}
     * @throws org.springframework.transaction.IllegalTransactionStateException if no transaction is active
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void release(UUID campaignId, UUID productId, UUID customerId, int quantity) {
        requireArguments(campaignId, productId, customerId, quantity);
        if (!repository.tryRelease(campaignId, productId, customerId, quantity)) {
            throw new IllegalStateException("Releasing " + quantity + " units of product " + productId + " in campaign "
                    + campaignId + " matched no quota row: the customer's holdings do not cover the reservation");
        }
    }

    private static void requireArguments(UUID campaignId, UUID productId, UUID customerId, int quantity) {
        Objects.requireNonNull(campaignId, "campaignId");
        Objects.requireNonNull(productId, "productId");
        Objects.requireNonNull(customerId, "customerId");
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive, was " + quantity);
        }
    }
}
