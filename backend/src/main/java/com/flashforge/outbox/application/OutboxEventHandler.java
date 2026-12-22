package com.flashforge.outbox.application;

import java.time.Duration;

import com.flashforge.outbox.domain.OutboxEventType;

/**
 * Handles the events of one type for the outbox dispatcher (OUT-003, {@code Architecture.md} §6.8, §6.9). Register
 * a handler as a Spring bean; at most one per type. Only types whose catalog entry names a handler need one (today
 * {@code OrderCreated}, PAY-002); events of the other types are marked {@code PROCESSED} without a handler.
 *
 * <p><b>Contract.</b> {@link #handle} is called on a worker thread, outside any transaction, with the event's
 * correlation ID in the MDC. It opens its own transactions and must end in exactly one of these ways:
 * <ul>
 *   <li><b>Done:</b> apply the business effect and call {@link OutboxEventCompletion#markProcessed} in the
 *       <i>same</i> transaction, as its last write (lock order §8: business rows first, {@code outbox_events}
 *       last). If the lease was lost, {@code markProcessed} throws {@link OutboxLeaseLostException} and the whole
 *       transaction, business effect included, rolls back; let the exception propagate.</li>
 *   <li><b>Temporary failure:</b> throw any other runtime exception. Nothing of the failed transaction is
 *       committed; the dispatcher schedules a retry with backoff, or dead-letters the event after the last
 *       attempt (OUT-004).</li>
 *   <li><b>Permanent failure:</b> throw {@link NonRetryableOutboxEventException}; the event is dead-lettered at
 *       once, without further attempts.</li>
 * </ul>
 * Returning without a committed {@code markProcessed} counts as a temporary failure.
 *
 * <p><b>Idempotency.</b> Delivery is at least once: after a crash, a lost lease or an Admin replay (OUT-005) the
 * same event, or the same business fact, can be handled again. A handler therefore keys its effect on the
 * business key of the catalog (§6.9, e.g. {@code paymentAttemptId}), never on the event ID, and applies it through
 * a conditional transition ({@code UPDATE ... WHERE <key> AND status IN (<sources>)}): when the gate changes no
 * row the effect has already happened, the handler writes nothing else and still marks the event
 * {@code PROCESSED}. Within one claim the lease token keeps two owners from both committing: only the current
 * token's {@code markProcessed} changes the row.
 *
 * <p><b>External calls</b> are never made inside a transaction. Right before one, the handler renews the lease in
 * a short transaction with {@link OutboxEventCompletion#renewLease} (together with any "call started" record, e.g.
 * D0 of §6.3); if that throws {@link OutboxLeaseLostException} the call is not made. The result is then recorded in
 * a new transaction that ends with {@code markProcessed}. A handler that calls out declares the client timeout of
 * that call in {@link #externalCallTimeout()}; the application does not start if the lease is too short for it
 * (ADR-010 §3, O-17).
 *
 * <p>Exception messages end up in {@code outbox_events.last_error} and the log: they must not contain secrets or
 * personal data.
 */
public interface OutboxEventHandler {

    /** The event type this handler handles. */
    OutboxEventType eventType();

    /**
     * The client timeout (connect + read) of the longest external call the handler makes per lease renewal;
     * {@link Duration#ZERO} for a handler without external calls.
     */
    default Duration externalCallTimeout() {
        return Duration.ZERO;
    }

    /** Handles one claimed event; see the class comment for the contract. */
    void handle(ClaimedOutboxEvent event);
}
