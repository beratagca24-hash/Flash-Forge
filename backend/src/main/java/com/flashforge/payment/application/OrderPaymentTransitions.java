package com.flashforge.payment.application;

import java.util.UUID;

/**
 * The order and reservation parts of the payment outcome transitions ({@code Architecture.md} §6.0: T4, T5, T7). The
 * order module implements it: the order module depends on this module (it creates the attempt in T2), so this
 * module asks through its own interface instead of depending on the order module.
 *
 * <p>Both methods run inside the caller's transaction, right after the caller's attempt gate changed the attempt
 * (lock order §8: {@code payment_attempts} → {@code orders} → {@code reservations} →
 * ({@code customer_campaign_quotas}) → {@code inventory}). Every update must hit exactly one row (§6.0,
 * implementation rule 3); otherwise they throw {@link IllegalStateException} and the caller's whole transaction,
 * the attempt gate included, rolls back.
 */
public interface OrderPaymentTransitions {

    /**
     * T4: order {@code PENDING_PAYMENT} → {@code CONFIRMED}, its reservation {@code PAYMENT_PENDING} →
     * {@code CONFIRMED}, the stock sold ({@code on_hand -= q}, {@code reserved -= q}). The quota does not change.
     *
     * @throws IllegalStateException if the order or its reservation is not in the source state, or the stock does
     *     not cover the reservation
     * @throws org.springframework.transaction.IllegalTransactionStateException if no transaction is active
     */
    void confirm(UUID orderId);

    /**
     * T5 and T7: order {@code PENDING_PAYMENT} → {@code PAYMENT_FAILED}, its reservation {@code PAYMENT_PENDING} →
     * {@code RELEASED}, the stock released once ({@code reserved -= q}); (CAM-003) quota {@code -= q}.
     *
     * @throws IllegalStateException if the order or its reservation is not in the source state, or the stock does
     *     not cover the reservation
     * @throws org.springframework.transaction.IllegalTransactionStateException if no transaction is active
     */
    void release(UUID orderId);
}
