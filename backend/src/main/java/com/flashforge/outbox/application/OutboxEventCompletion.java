package com.flashforge.outbox.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.flashforge.outbox.infrastructure.OutboxEventRepository;
import com.flashforge.shared.worker.WorkerLeaseProperties;

/**
 * The writes a handler makes on its own event (OUT-002, OUT-003), always inside the handler's transaction and
 * always guarded by the claim's lease token (ADR-010 §2). Neither method opens a transaction: called without one,
 * they fail ({@link Propagation#MANDATORY}), because a completion outside the business transaction could commit
 * without its effect or the effect without it.
 */
@Service
public class OutboxEventCompletion {

    private final OutboxEventRepository events;
    private final WorkerLeaseProperties leaseProperties;

    public OutboxEventCompletion(OutboxEventRepository events, WorkerLeaseProperties leaseProperties) {
        this.events = events;
        this.leaseProperties = leaseProperties;
    }

    /**
     * Marks the event {@code PROCESSED} in the caller's transaction (§6.8: "in the same transaction as the business
     * transition"). Call it as the last write of that transaction, after the business rows (lock order §8).
     *
     * @throws OutboxLeaseLostException if the claim no longer owns the event; the caller's transaction must roll
     *     back, business effect included
     * @throws org.springframework.transaction.IllegalTransactionStateException if no transaction is active
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void markProcessed(ClaimedOutboxEvent event) {
        if (events.markProcessed(event.id(), event.leaseToken()) == 0) {
            throw new OutboxLeaseLostException(event.id());
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                event.markCompleted();
            }
        });
    }

    /**
     * Renews the lease by {@code flashforge.worker.lease} from now on the database clock, right before an external
     * call (ADR-010 §3): only while this claim's token owns the event and its lease has not expired; an expired
     * lease is never revived. Part of a short transaction that commits before the call (e.g. D0, §6.3).
     *
     * @throws OutboxLeaseLostException if the lease was lost or has expired; the call must not be made, and the
     *     caller's transaction must roll back
     * @throws org.springframework.transaction.IllegalTransactionStateException if no transaction is active
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void renewLease(ClaimedOutboxEvent event) {
        if (events.renewLease(event.id(), event.leaseToken(), leaseProperties.lease()) == 0) {
            throw new OutboxLeaseLostException(event.id());
        }
    }
}
