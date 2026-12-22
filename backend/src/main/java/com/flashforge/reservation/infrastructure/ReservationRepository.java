package com.flashforge.reservation.infrastructure;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.flashforge.reservation.domain.ReservationStatus;

/**
 * JDBC access to {@code reservations} and {@code reservation_items}. These tables are written only through
 * JDBC (ADR-011); no JPA entity maps them. Methods join the caller's transaction.
 */
@Repository
public class ReservationRepository {

    private final JdbcClient jdbcClient;

    public ReservationRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /**
     * Inserts an {@code ACTIVE} reservation that expires {@code ttl} after the database clock
     * ({@code clock_timestamp()}, ADR-009).
     *
     * @param correlationId the creating request's correlation ID, {@code null} outside a request
     * @return {@code expires_at} as stored
     */
    public Instant insertActive(UUID id, UUID customerId, UUID campaignId, Duration ttl, String correlationId) {
        return jdbcClient.sql("""
                        INSERT INTO reservations (id, customer_id, campaign_id, status, expires_at, correlation_id)
                        VALUES (:id, :customerId, :campaignId, :status,
                                clock_timestamp() + :ttlMillis * INTERVAL '1 millisecond', :correlationId)
                        RETURNING expires_at
                        """)
                .param("id", id)
                .param("customerId", customerId)
                .param("campaignId", campaignId)
                .param("status", ReservationStatus.ACTIVE.name())
                .param("ttlMillis", ttl.toMillis())
                .param("correlationId", correlationId)
                .query(OffsetDateTime.class)
                .single()
                .toInstant();
    }

    /** @param unitPrice the price snapshot; never updated afterwards */
    public void insertItem(UUID id, UUID reservationId, UUID productId, int quantity, BigDecimal unitPrice,
            String currency) {
        jdbcClient.sql("""
                        INSERT INTO reservation_items (id, reservation_id, product_id, quantity, unit_price, currency)
                        VALUES (:id, :reservationId, :productId, :quantity, :unitPrice, :currency)
                        """)
                .param("id", id)
                .param("reservationId", reservationId)
                .param("productId", productId)
                .param("quantity", quantity)
                .param("unitPrice", unitPrice)
                .param("currency", currency)
                .update();
    }
}
