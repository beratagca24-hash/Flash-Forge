package com.flashforge.payment.application;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.flashforge.outbox.application.ClaimedOutboxEvent;
import com.flashforge.outbox.application.NonRetryableOutboxEventException;
import com.flashforge.outbox.application.OutboxEventCompletion;
import com.flashforge.outbox.application.OutboxEventHandler;
import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.payment.application.PaymentGateway.Authorization;
import com.flashforge.shared.transaction.TransientDbRetryExecutor;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Starts the payment of a new order: the outbox handler of {@code OrderCreated} (PAY-002, {@code Architecture.md}
 * §6.3, §6.9). The handler contract is {@link OutboxEventHandler}'s; this class adds the payment steps:
 *
 * <ol>
 *   <li><b>D0</b>, a short READ COMMITTED transaction: the dispatch record on the attempt
 *       ({@link PaymentAttemptTransitions#recordDispatch}), then the token-guarded lease renewal
 *       ({@link OutboxEventCompletion#renewLease}; lock order {@code payment_attempts} → {@code outbox_events}).
 *       If the attempt is not {@code PENDING} any more (handled before, recovered by T6', or a late redelivery),
 *       {@code authorize} is not called: the event is marked {@code PROCESSED} in this transaction and the work is
 *       done. If the lease was lost, the transaction rolls back and {@code authorize} is not called (O-16).</li>
 *   <li>{@code authorize} with the attempt's ID, amount and currency, <b>outside any transaction</b>, with the
 *       gateway's 3 s client timeout.</li>
 *   <li>The outcome in one READ COMMITTED transaction: the attempt gate first, then the order, reservation and
 *       stock, the outcome event, and {@link OutboxEventCompletion#markProcessed} last. A lost lease rolls all of it
 *       back (O-15).</li>
 * </ol>
 *
 * <table>
 *   <caption>Outcome mapping (§6.3)</caption>
 *   <tr><th>{@code authorize}</th><th>Transition</th><th>Event</th></tr>
 *   <tr><td>{@code SUCCEEDED}</td><td>T4</td><td>{@code PROCESSED}</td></tr>
 *   <tr><td>{@code FAILED}</td><td>T5</td><td>{@code PROCESSED}</td></tr>
 *   <tr><td>{@code VOIDED} (tombstone)</td><td>T7</td><td>{@code PROCESSED}</td></tr>
 *   <tr><td>{@code PENDING}, timeout, lost response</td><td>T6</td><td>{@code PROCESSED}</td></tr>
 *   <tr><td>request not sent</td><td>none (attempt stays {@code PENDING})</td><td>retry / {@code DEAD_LETTER}</td></tr>
 *   <tr><td>{@code INVALID_REQUEST}</td><td>none</td><td>{@code DEAD_LETTER}</td></tr>
 * </table>
 *
 * <p><b>Redelivery</b> (crash, lost lease, replay) runs the same steps again: while the attempt is still
 * {@code PENDING}, D0 counts another dispatch ({@code authorization_started_at} stays) and {@code authorize} goes
 * out again with the same ID, amount and currency, so the provider returns its recorded decision and no second
 * payment is made (ADR-008 §5a); once the attempt has left {@code PENDING}, D0 changes nothing and no request is
 * sent. The handler's idempotency key is therefore the {@code paymentAttemptId} of the payload (§6.9), never the
 * event ID.
 *
 * <p>Transactions that a transient database error aborted ({@code 40P01}, {@code 40001}, {@code 55P03}) are tried
 * again by {@link TransientDbRetryExecutor} before the event as a whole is retried, so a deadlock does not cost
 * another {@code authorize}.
 */
@Component
public class PaymentInitiationHandler implements OutboxEventHandler {

    private static final Logger log = LoggerFactory.getLogger(PaymentInitiationHandler.class);

    private final PaymentAttemptTransitions transitions;
    private final PaymentGateway gateway;
    private final OutboxEventCompletion completion;
    private final TransientDbRetryExecutor retryExecutor;
    private final TransactionTemplate transaction;
    private final JsonMapper jsonMapper;
    private final Duration gatewayTimeout;

    public PaymentInitiationHandler(PaymentAttemptTransitions transitions, PaymentGateway gateway,
            OutboxEventCompletion completion, TransientDbRetryExecutor retryExecutor,
            PlatformTransactionManager transactionManager, JsonMapper jsonMapper, PaymentProperties properties) {
        this.transitions = Objects.requireNonNull(transitions, "transitions");
        this.gateway = Objects.requireNonNull(gateway, "gateway");
        this.completion = Objects.requireNonNull(completion, "completion");
        this.retryExecutor = Objects.requireNonNull(retryExecutor, "retryExecutor");
        this.transaction = new TransactionTemplate(transactionManager);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.jsonMapper = Objects.requireNonNull(jsonMapper, "jsonMapper");
        this.gatewayTimeout = properties.gateway().timeout();
    }

    @Override
    public OutboxEventType eventType() {
        return OutboxEventType.ORDER_CREATED;
    }

    /** The gateway's client timeout ({@code flashforge.payment.gateway.timeout}); the lease must cover it (O-17). */
    @Override
    public Duration externalCallTimeout() {
        return gatewayTimeout;
    }

    @Override
    public void handle(ClaimedOutboxEvent event) {
        UUID attemptId = paymentAttemptId(event);
        Optional<PaymentDispatch> dispatch = retryExecutor.call(() -> transaction.execute(status -> dispatch(event,
                attemptId)));
        if (dispatch.isEmpty()) {
            log.info("Payment attempt {} is no longer PENDING; authorize not sent, {} completed", attemptId, event);
            return;
        }
        Authorization authorization;
        try {
            authorization = gateway.authorize(attemptId, dispatch.get().amount(), dispatch.get().currency());
        } catch (PaymentOutcomeUnknownException unknown) {
            // The request may have reached the provider: never retry blindly, never assume a failure (T6).
            log.warn("Authorize of payment attempt {} ended without a response: {}", attemptId, unknown.getMessage());
            complete(event, () -> transitions.markUnknownAfterTimeout(attemptId), attemptId, "T6 (UNKNOWN)");
            return;
        }
        // A PaymentRequestNotSentException propagates: the request had no effect, the dispatcher retries the event.
        log.info("Authorize of payment attempt {} answered {}", attemptId, authorization.status());
        switch (authorization.status()) {
            case SUCCEEDED -> complete(event, () -> transitions.succeed(attemptId), attemptId, "T4 (SUCCEEDED)");
            case FAILED -> complete(event, () -> transitions.fail(attemptId, authorization.failureCode()), attemptId,
                    "T5 (FAILED)");
            case VOIDED -> complete(event, () -> transitions.markVoided(attemptId), attemptId, "T7 (VOIDED)");
            case PENDING -> complete(event, () -> transitions.markUnknownAfterTimeout(attemptId), attemptId,
                    "T6 (UNKNOWN)");
            case INVALID_REQUEST -> throw new NonRetryableOutboxEventException("The payment provider rejected the"
                    + " authorize of payment attempt " + attemptId + " as INVALID_REQUEST (amount or currency differ"
                    + " from its first request)");
        }
    }

    /** D0, inside its transaction. */
    private Optional<PaymentDispatch> dispatch(ClaimedOutboxEvent event, UUID attemptId) {
        Optional<PaymentDispatch> dispatch = transitions.recordDispatch(attemptId);
        if (dispatch.isEmpty()) {
            if (!transitions.exists(attemptId)) {
                throw new NonRetryableOutboxEventException("Payment attempt " + attemptId + " of " + event
                        + " does not exist");
            }
            completion.markProcessed(event);
            return Optional.empty();
        }
        completion.renewLease(event);
        return dispatch;
    }

    /** The outcome transaction: the transition, then the event's completion as the last write. */
    private void complete(ClaimedOutboxEvent event, BooleanSupplier transition, UUID attemptId, String name) {
        boolean applied = retryExecutor.call(() -> transaction.execute(status -> {
            boolean changed = transition.getAsBoolean();
            completion.markProcessed(event);
            return changed;
        }));
        if (applied) {
            log.info("Payment attempt {}: {} applied", attemptId, name);
        } else {
            log.info("Payment attempt {} is no longer PENDING; {} not applied, the outcome is left to reconciliation",
                    attemptId, name);
        }
    }

    private UUID paymentAttemptId(ClaimedOutboxEvent event) {
        try {
            JsonNode id = jsonMapper.readTree(event.payload()).get("paymentAttemptId");
            if (id == null || !id.isString()) {
                throw new NonRetryableOutboxEventException(event + " has no paymentAttemptId");
            }
            return UUID.fromString(id.asString());
        } catch (JacksonException | IllegalArgumentException invalid) {
            throw new NonRetryableOutboxEventException(event + " has an unreadable payload", invalid);
        }
    }
}
