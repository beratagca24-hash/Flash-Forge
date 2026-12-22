package com.flashforge.reservation.application;

import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.flashforge.inventory.application.InventoryService;
import com.flashforge.outbox.application.OutboxWriter;
import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.reservation.domain.ReservationExpiredException;
import com.flashforge.reservation.domain.ReservationNotActiveException;
import com.flashforge.reservation.domain.ReservationNotFoundException;
import com.flashforge.reservation.domain.ReservationStatus;
import com.flashforge.reservation.infrastructure.ReservationRepository;
import com.flashforge.reservation.infrastructure.ReservationRepository.ExpiredItem;
import com.flashforge.reservation.infrastructure.ReservationRepository.StoredItem;
import com.flashforge.shared.transaction.CommandTransaction;

/**
 * State transitions of a reservation after its creation (RES-003, ORD-001, {@code Architecture.md} §6.0): T2
 * (the reservation part of an order) and T3 (expiry). T1 (creation, {@code — → ACTIVE}) is an insert in
 * {@link ReservationCreation}. T4, T5 and T7 come with payments (PAY-002).
 *
 * <p>Every transition follows the implementation rules of §6.0: the reservation row changes through a
 * conditional UPDATE whose WHERE clause is the guard ({@code WHERE id = :id AND status IN (<sources>)});
 * when it changes no row, nothing else is written (no stock, no quota, no outbox event) and the caller treats
 * it as a no-op; when it changes the row, every other update must hit its row too, or the whole transaction
 * rolls back.
 *
 * <p>T3 locks existing rows in the order of §8: {@code reservations} → ({@code customer_campaign_quotas},
 * CAM-003) → {@code inventory}; the event is a new row. T2 locks only the reservation, after the idempotency
 * claim of its caller.
 */
@Service
public class ReservationTransitions {

    private final ReservationRepository reservations;
    private final InventoryService inventory;
    private final OutboxWriter outbox;

    public ReservationTransitions(ReservationRepository reservations, InventoryService inventory,
            OutboxWriter outbox) {
        this.reservations = reservations;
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
     * {@code EXPIRED}, its stock released once and a {@code ReservationExpired} event written, in one
     * transaction. Any other state, an unexpired reservation and a repeated call change nothing.
     *
     * @return {@code true} if the reservation expired now; {@code false} if the guard did not hold
     * @throws IllegalStateException if the reservation changed but its stock could not be released (the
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

    /** Runs inside the caller's transaction. */
    private boolean applyExpiry(UUID reservationId) {
        Optional<ExpiredItem> expired = reservations.markExpired(reservationId);
        if (expired.isEmpty()) {
            return false;
        }
        ExpiredItem item = expired.get();
        // CAM-003: the per-customer quota decrement belongs here, between the reservation gate and the stock
        // release (lock order §8: reservations → customer_campaign_quotas → inventory).
        inventory.release(item.productId(), item.quantity());
        outbox.append(OutboxEventType.RESERVATION_EXPIRED, reservationId,
                new ReservationExpiredPayload(reservationId, item.productId(), item.quantity()));
        return true;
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
