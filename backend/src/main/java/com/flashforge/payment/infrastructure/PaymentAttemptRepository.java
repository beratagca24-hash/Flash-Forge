package com.flashforge.payment.infrastructure;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.flashforge.payment.domain.PaymentAttemptStatus;

/**
 * JDBC access to {@code payment_attempts}. The table is written only through JDBC (ADR-011); no JPA entity maps
 * it. Methods join the caller's transaction.
 */
@Repository
public class PaymentAttemptRepository {

    /** The only provider of the MVP ({@code ck_payment_attempts_provider}). */
    private static final String PROVIDER = "SIMULATED";

    private final JdbcClient jdbcClient;

    public PaymentAttemptRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /**
     * Inserts a {@code PENDING} attempt that was never sent to the provider: {@code authorization_started_at}
     * is {@code NULL} and {@code authorize_request_count} 0 until the first dispatch (D0, PAY-002); no lease, no
     * reconciliation schedule.
     *
     * @param correlationId the creating request's correlation ID, {@code null} outside a request
     */
    public void insertPending(UUID id, UUID orderId, int attemptNumber, BigDecimal amount, String currency,
            String correlationId) {
        jdbcClient.sql("""
                        INSERT INTO payment_attempts (id, order_id, attempt_number, provider, status, amount, currency,
                                                      correlation_id)
                        VALUES (:id, :orderId, :attemptNumber, :provider, :status, :amount, :currency, :correlationId)
                        """)
                .param("id", id)
                .param("orderId", orderId)
                .param("attemptNumber", attemptNumber)
                .param("provider", PROVIDER)
                .param("status", PaymentAttemptStatus.PENDING.name())
                .param("amount", amount)
                .param("currency", currency)
                .param("correlationId", correlationId)
                .update();
    }

    /** @return the status of the order's latest attempt (the only one in the MVP); empty if it has none */
    public Optional<PaymentAttemptStatus> findLatestStatus(UUID orderId) {
        return jdbcClient.sql("""
                        SELECT status
                          FROM payment_attempts
                         WHERE order_id = :orderId
                         ORDER BY attempt_number DESC
                         LIMIT 1
                        """)
                .param("orderId", orderId)
                .query((rs, rowNum) -> PaymentAttemptStatus.valueOf(rs.getString("status")))
                .optional();
    }
}
