package com.flashforge.reservation.application;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.flashforge.campaign.application.CustomerCampaignQuotas;
import com.flashforge.inventory.application.InventoryService;
import com.flashforge.outbox.application.OutboxWriter;
import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.reservation.domain.ReservationExpiredException;
import com.flashforge.reservation.domain.ReservationNotActiveException;
import com.flashforge.reservation.domain.ReservationNotFoundException;
import com.flashforge.reservation.domain.ReservationStatus;
import com.flashforge.reservation.infrastructure.ReservationRepository;
import com.flashforge.reservation.infrastructure.ReservationRepository.HeldItem;
import com.flashforge.reservation.infrastructure.ReservationRepository.StoredItem;
import com.flashforge.shared.transaction.CommandTransaction;

/**
 * State transitions of a reservation after its creation (RES-003, ORD-001, PAY-002, {@code Architecture.md} §6.0):
 * T2 (the reservation part of an order), T3 (expiry) and the reservation parts of the payment outcomes T4
 * ({@link #confirmSale}) and T5/T7 ({@link #releaseAfterPayment}). T1 (creation, {@code — → ACTIVE}) is an insert
 * in {@link ReservationCreation}.
 *
 * <p>Every transition follows the implementation rules of §6.0: the reservation row changes through a
 * conditional UPDATE whose WHERE clause is the guard ({@code WHERE id = :id AND status IN (<sources>)});
 * when it changes no row, nothing else is written (no stock, no quota, no outbox event) and the caller treats
 * it as a no-op; when it changes the row, every other update must hit its row too, or the whole transaction
 * rolls back.
 *
 * <p>T3 locks existing rows in the order of §8: {@code reservations} → {@code customer_campaign_quotas} (CAM-003)
 * → {@code inventory}; the event is a new row. T2 locks only the reservation, after the idempotency claim of its
 * caller. T4, T5 and T7 lock the reservation after the attempt and the order of their caller (§8:
 * {@code payment_attempts} → {@code orders} → {@code reservations} → {@code customer_campaign_quotas} (T5, T7) →
 * {@code inventory}); they write no event of their own (the payment module writes the outcome event).
 *
 * <p>T3, T5 and T7 give the customer's quota back together with the stock; T4 does not, because a purchase keeps
 * counting against the per-customer limit (CAM-003, invariant 6).
 */
@Service
public class ReservationTransitions {

    private final ReservationRepository reservations;
    private final CustomerCampaignQuotas quotas;
    private final InventoryService inventory;
    private final OutboxWriter outbox;

    public ReservationTransitions(ReservationRepository reservations, CustomerCampaignQuotas quotas,
            InventoryService inventory, OutboxWriter outbox) {
        this.reservations = reservations;
        this.quotas = quotas;
        this.inventory = inventory;
        this.outbox = outbox;
    }

    /**
     * The reservation part of T2 ({@code Architecture.md} §6.2, steps 2 and 3), inside the order's transaction:
     * lock the customer's reservation ({@code SELECT ... FOR UPDATE}), then move it {@code ACTIVE} →
     * {@code PAYMENT_PENDING} with a conditional UPDATE that compares {@code expires_at} with
     * {@code clock_timestamp()}. The time is read only after the lock is held, so a wait for the lock can never
     * let an expired reservation through (ADR-009). The stock stays reserved: T2 does not touch inventory.
     *
     * <p>The lock also orders T2 against the expiry worker (T3): while T2 holds it, the worker's
     * {@code SKIP LOCKED} scan passes the row over, and after T2 commits the reservation is no longer
     * {@code ACTIVE}; if the worker holds it first, T2 waits and then reads {@code EXPIRED}. Exactly one of them
     * changes the reservation.
     *
     * @param customerId the logged-in customer; the reservation must be theirs
     * @return the reservation's item with its price snapshot, for the order
     * @throws ReservationNotFoundException if the reservation does not exist or belongs to another customer
     * @throws ReservationNotActiveException if the reservation is not {@code ACTIVE} (checked first)
     * @throws ReservationExpiredException if it is {@code ACTIVE} but its time ran out on the database clock
     * @throws org.springframework.transaction.IllegalTransactionStateException if no transaction is active
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public ReservedItem startPayment(UUID reservationId, UUID customerId) {
        ReservationStatus lockedStatus = reservations.lockOwned(reservationId, customerId)
                .orElseThrow(() -> new ReservationNotFoundException(reservationId));
        Optional<StoredItem> changed = reservations.markPaymentPending(reservationId);
        if (changed.isEmpty()) {
            // Error order: ApiSpecification.md §4.7. The row is locked, so its status cannot have changed since
            // the read; an ACTIVE row that the guard refused has expired.
            if (lockedStatus != ReservationStatus.ACTIVE) {
                throw new ReservationNotActiveException(reservationId);
            }
            throw new ReservationExpiredException(reservationId);
        }
        StoredItem item = changed.get();
        return new ReservedItem(item.productId(), item.quantity(), item.unitPrice(), item.currency());
    }

    /**
     * T3 on one reservation: {@code ACTIVE} and {@code expires_at} passed on the database clock →
     * {@code EXPIRED}, its quota and stock released once and a {@code ReservationExpired} event written, in one
     * transaction. Any other state, an unexpired reservation and a repeated call change nothing.
     *
     * @return {@code true} if the reservation expired now; {@code false} if the guard did not hold
     * @throws IllegalStateException if the reservation changed but its quota or stock could not be released (the
     *     transaction rolls back, the status change included)
     */
    @CommandTransaction
    public boolean expire(UUID reservationId) {
        return applyExpiry(reservationId);
    }

    /**
     * One unit of work of the expiry worker ({@code Architecture.md} §6.4, ADR-010 §1): in one transaction, lock
     * the due {@code ACTIVE} reservation that expired first ({@code FOR UPDATE SKIP LOCKED}) and apply T3 to it.
     * The row lock is held until commit, so no other worker and no order (T2) can take the reservation
     * meanwhile.
     *
     * @param excluded reservations to pass over in this scan
     * @param onClaimed told the locked reservation's ID before T3 is applied, so that the caller knows which
     *     reservation a failure belongs to
     */
    @CommandTransaction
    public ExpiryOutcome expireNextDue(Collection<UUID> excluded, Consumer<UUID> onClaimed) {
        Optional<UUID> due = reservations.lockNextExpired(excluded);
        if (due.isEmpty()) {
            return ExpiryOutcome.NONE_DUE;
        }
        onClaimed.accept(due.get());
        return applyExpiry(due.get()) ? ExpiryOutcome.EXPIRED : ExpiryOutcome.UNCHANGED;
    }

    /**
     * The reservation part of T4 ({@code Architecture.md} §6.0), inside the payment outcome's transaction:
     * {@code PAYMENT_PENDING} → {@code CONFIRMED} and the stock sold ({@code on_hand -= q}, {@code reserved -= q}).
     * The quota does not change: a confirmed purchase keeps counting against the customer's limit (CAM-003).
     *
     * <p>Called only after the attempt and order gates changed their rows, so the reservation must change too
     * (§6.0, implementation rule 3; invariant 1).
     *
     * @throws IllegalStateException if the reservation is not {@code PAYMENT_PENDING} or the stock does not cover
     *     it; the caller's whole transaction rolls back
     * @throws org.springframework.transaction.IllegalTransactionStateException if no transaction is active
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void confirmSale(UUID reservationId) {
        HeldItem item = afterPayment(reservationId, ReservationStatus.CONFIRMED);
        inventory.sell(item.productId(), item.quantity());
    }

    /**
     * The reservation part of T5 and T7 ({@code Architecture.md} §6.0), inside the payment outcome's transaction:
     * {@code PAYMENT_PENDING} → {@code RELEASED}, the customer's quota given back ({@code held -= q}, CAM-003) and
     * the stock released once ({@code reserved -= q}).
     *
     * <p>Called only after the attempt and order gates changed their rows, so the reservation must change too
     * (§6.0, implementation rule 3; invariant 1).
     *
     * @throws IllegalStateException if the reservation is not {@code PAYMENT_PENDING} or the quota or the stock
     *     does not cover it; the caller's whole transaction rolls back
     * @throws org.springframework.transaction.IllegalTransactionStateException if no transaction is active
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseAfterPayment(UUID reservationId) {
        HeldItem item = afterPayment(reservationId, ReservationStatus.RELEASED);
        release(item);
    }

    private HeldItem afterPayment(UUID reservationId, ReservationStatus target) {
        return reservations.markAfterPayment(reservationId, target, List.of(ReservationStatus.PAYMENT_PENDING))
                .orElseThrow(() -> new IllegalStateException("Reservation " + reservationId + " is not"
                        + " PAYMENT_PENDING although its order and payment attempt were: cannot move it to " + target));
    }

    /** Runs inside the caller's transaction. */
    private boolean applyExpiry(UUID reservationId) {
        Optional<HeldItem> expired = reservations.markExpired(reservationId);
        if (expired.isEmpty()) {
            return false;
        }
        HeldItem item = expired.get();
        release(item);
        outbox.append(OutboxEventType.RESERVATION_EXPIRED, reservationId,
                new ReservationExpiredPayload(reservationId, item.productId(), item.quantity()));
        return true;
    }

    /**
     * The quota and the stock a reservation gave up (T3, T5, T7), between the reservation gate and the event, in the
     * lock order of §8: {@code reservations} (already locked) → {@code customer_campaign_quotas} → {@code inventory}.
     */
    private void release(HeldItem item) {
        quotas.release(item.campaignId(), item.productId(), item.customerId(), item.quantity());
        inventory.release(item.productId(), item.quantity());
    }

    /** What one unit of work of the expiry worker did. */
    public enum ExpiryOutcome {
        /** No unlocked {@code ACTIVE} reservation is due: the round is over. */
        NONE_DUE,
        /** A reservation expired. */
        EXPIRED,
        /** A reservation was locked but the T3 guard did not hold; nothing changed. */
        UNCHANGED
    }
}
