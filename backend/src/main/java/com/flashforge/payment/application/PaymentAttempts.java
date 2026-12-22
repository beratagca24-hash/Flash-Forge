package com.flashforge.payment.application;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.flashforge.payment.domain.PaymentAttemptStatus;
import com.flashforge.payment.infrastructure.PaymentAttemptRepository;
import com.flashforge.shared.correlation.CorrelationId;

/**
 * The payment attempts of orders: the only way other modules create or read them ({@code Architecture.md} §4).
 */
@Service
public class PaymentAttempts {

    /** MVP: every order has exactly one attempt ({@code Architecture.md} §6.0, implementation rule 4). */
    static final int FIRST_ATTEMPT = 1;

    private final PaymentAttemptRepository attempts;

    public PaymentAttempts(PaymentAttemptRepository attempts) {
        this.attempts = attempts;
    }

    /**
     * Creates the order's attempt as {@code PENDING} ({@code — → PENDING} of T2), in the caller's transaction.
     * Its ID is the idempotency key of every {@code authorize} for it and is never regenerated; the amount and
     * currency are the ones every {@code authorize} carries. The correlation ID comes from the MDC
     * ({@link CorrelationId#MDC_KEY}).
     *
     * @param amount the order total; positive
     * @return the new attempt's ID
     * @throws org.springframework.transaction.IllegalTransactionStateException if no transaction is active
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID createPending(UUID orderId, BigDecimal amount, String currency) {
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        UUID id = UUID.randomUUID();
        attempts.insertPending(id, orderId, FIRST_ATTEMPT, amount, currency, MDC.get(CorrelationId.MDC_KEY));
        return id;
    }

    /** @return the status of the order's current attempt; empty if the order has none (or does not exist) */
    public Optional<PaymentAttemptStatus> currentStatus(UUID orderId) {
        return attempts.findLatestStatus(orderId);
    }
}
