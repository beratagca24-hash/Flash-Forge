package com.flashforge.reservation.infrastructure;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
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

    /**
     * The customer's reservation with its items, for {@code GET /reservations/{id}}. The ownership condition is
     * part of the query (SEC-003): someone else's reservation is not found, exactly like an unknown one.
     *
     * @param principalId the logged-in customer
     */
    public Optional<StoredReservation> findOwned(UUID id, UUID principalId) {
        List<StoredRow> rows = jdbcClient.sql("""
                        SELECT r.id, r.campaign_id, r.status, r.expires_at,
                               ri.product_id, ri.quantity, ri.unit_price, ri.currency
                          FROM reservations r
                          JOIN reservation_items ri ON ri.reservation_id = r.id
                         WHERE r.id = :id AND r.customer_id = :principalId
                         ORDER BY ri.product_id
                        """)
                .param("id", id)
                .param("principalId", principalId)
                .query((rs, rowNum) -> new StoredRow(rs.getObject("id", UUID.class),
                        rs.getObject("campaign_id", UUID.class), ReservationStatus.valueOf(rs.getString("status")),
                        rs.getObject("expires_at", OffsetDateTime.class).toInstant(),
                        new StoredItem(rs.getObject("product_id", UUID.class), rs.getInt("quantity"),
                                rs.getBigDecimal("unit_price"), rs.getString("currency"))))
                .list();
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        StoredRow first = rows.getFirst();
        return Optional.of(new StoredReservation(first.id(), first.campaignId(), first.status(), first.expiresAt(),
                rows.stream().map(StoredRow::item).toList()));
    }

    /**
     * Locks the {@code ACTIVE} reservation that expired first, skipping rows other transactions hold: the scan of
     * the expiry worker (T3, {@code Architecture.md} §6.4, ADR-010 §1). The lock is held until the caller's
     * transaction ends, so the transition must follow in the same transaction.
     *
     * <p>A scan, so it compares with {@code statement_timestamp()} (ADR-009 §3) and can use the partial index
     * {@code ix_reservations_active_expires_at}. Under READ COMMITTED, {@code FOR UPDATE} checks the condition
     * again on the newest row version, so a reservation another transaction just changed is never returned.
     *
     * @param excluded reservations to pass over (those that already failed in the current round)
     * @return the locked reservation's ID, or empty if no unlocked reservation is due
     */
    public Optional<UUID> lockNextExpired(Collection<UUID> excluded) {
        String exclusion = excluded.isEmpty() ? "" : "AND id NOT IN (:excluded)";
        JdbcClient.StatementSpec statement = jdbcClient.sql("""
                        SELECT id
                          FROM reservations
                         WHERE status = :active
                           AND expires_at <= statement_timestamp()
                           %s
                         ORDER BY expires_at
                         LIMIT 1
                         FOR UPDATE SKIP LOCKED
                        """.formatted(exclusion))
                .param("active", ReservationStatus.ACTIVE.name());
        if (!excluded.isEmpty()) {
            statement = statement.param("excluded", List.copyOf(excluded));
        }
        return statement.query(UUID.class).optional();
    }

    /**
     * Transition T3 ({@code Architecture.md} §6.0): {@code ACTIVE} → {@code EXPIRED}, as a conditional UPDATE
     * whose WHERE clause is the transition's guard: the status is a source state of T3 and {@code expires_at}
     * has passed. The time is compared with {@code clock_timestamp()}, because the row is locked when the
     * decision is made (ADR-009 §2).
     *
     * @return the reservation's item and owner if the row changed; empty if the guard did not hold, in which case
     *     nothing changed and the caller must not apply any other effect of T3 (§6.0, implementation rule 2)
     */
    public Optional<HeldItem> markExpired(UUID id) {
        return jdbcClient.sql("""
                        UPDATE reservations r
                           SET status = :expired, updated_at = clock_timestamp()
                          FROM reservation_items ri
                         WHERE r.id = :id
                           AND ri.reservation_id = r.id
                           AND r.status IN (:sources)
                           AND r.expires_at <= clock_timestamp()
                        RETURNING r.customer_id, r.campaign_id, ri.product_id, ri.quantity
                        """)
                .param("id", id)
                .param("expired", ReservationStatus.EXPIRED.name())
                .param("sources", List.of(ReservationStatus.ACTIVE.name()))
                .query(ReservationRepository::heldItem)
                .optional();
    }

    /**
     * Locks the customer's reservation for transition T2 ({@code Architecture.md} §6.2, step 2): {@code SELECT ...
     * FOR UPDATE} with the ownership condition in the query (SEC-003). Waits for a transaction that holds the row
     * (another order or an expiry); under READ COMMITTED it then returns the newest committed status. The lock is
     * held until the caller's transaction ends.
     *
     * <p>The status read here only explains a refused transition; the decision itself is taken afterwards by
     * {@link #markPaymentPending}, on the database clock (ADR-009).
     *
     * @param principalId the logged-in customer
     * @return the locked reservation's status; empty if the reservation does not exist or belongs to another
     *     customer
     */
    public Optional<ReservationStatus> lockOwned(UUID id, UUID principalId) {
        return jdbcClient.sql("""
                        SELECT status
                          FROM reservations
                         WHERE id = :id AND customer_id = :principalId
                           FOR UPDATE
                        """)
                .param("id", id)
                .param("principalId", principalId)
                .query((rs, rowNum) -> ReservationStatus.valueOf(rs.getString("status")))
                .optional();
    }

    /**
     * Transition T2 ({@code Architecture.md} §6.0, §6.2 step 3): {@code ACTIVE} → {@code PAYMENT_PENDING}, as a
     * conditional UPDATE whose WHERE clause is the guard: the status is a source state of T2 and
     * {@code expires_at} has not passed. Call it after {@link #lockOwned} in the same transaction: the row is then
     * already locked, so this statement does not wait and {@code clock_timestamp()} is the time of the decision
     * (ADR-009 §2).
     *
     * @return the reservation's item (with its price snapshot) if the row changed; empty if the guard did not
     *     hold, in which case nothing changed and the caller must not apply any other effect of T2 (§6.0,
     *     implementation rule 2)
     */
    public Optional<StoredItem> markPaymentPending(UUID id) {
        return jdbcClient.sql("""
                        UPDATE reservations r
                           SET status = :paymentPending, updated_at = clock_timestamp()
                          FROM reservation_items ri
                         WHERE r.id = :id
                           AND ri.reservation_id = r.id
                           AND r.status IN (:sources)
                           AND r.expires_at > clock_timestamp()
                        RETURNING ri.product_id, ri.quantity, ri.unit_price, ri.currency
                        """)
                .param("id", id)
                .param("paymentPending", ReservationStatus.PAYMENT_PENDING.name())
                .param("sources", List.of(ReservationStatus.ACTIVE.name()))
                .query((rs, rowNum) -> new StoredItem(rs.getObject("product_id", UUID.class), rs.getInt("quantity"),
                        rs.getBigDecimal("unit_price"), rs.getString("currency")))
                .optional();
    }

    /**
     * A payment outcome transition of the reservation ({@code Architecture.md} §6.0: T4 → {@code CONFIRMED}, T5/T7
     * → {@code RELEASED}) as a conditional UPDATE whose WHERE clause is the guard. The reservation row was not locked
     * before; it is locked now, after the attempt and the order (lock order §8).
     *
     * @return the reservation's item (what the stock change applies to) if the row changed; empty if the guard did
     *     not hold
     */
    public Optional<HeldItem> markAfterPayment(UUID id, ReservationStatus target,
            Collection<ReservationStatus> sources) {
        return jdbcClient.sql("""
                        UPDATE reservations r
                           SET status = :target, updated_at = clock_timestamp()
                          FROM reservation_items ri
                         WHERE r.id = :id
                           AND ri.reservation_id = r.id
                           AND r.status IN (:sources)
                        RETURNING r.customer_id, r.campaign_id, ri.product_id, ri.quantity
                        """)
                .param("id", id)
                .param("target", target.name())
                .param("sources", sources.stream().map(ReservationStatus::name).toList())
                .query(ReservationRepository::heldItem)
                .optional();
    }

    /** A reservation as stored; {@code items} holds exactly one item in the MVP. */
    public record StoredReservation(UUID id, UUID campaignId, ReservationStatus status, Instant expiresAt,
            List<StoredItem> items) {
    }

    /** @param unitPrice the price snapshot taken at reservation time */
    public record StoredItem(UUID productId, int quantity, BigDecimal unitPrice, String currency) {
    }

    /**
     * The stock a reservation holds: what T3, T5 and T7 give back and T4 sells; with the reservation's owner and
     * campaign, whose per-customer quota T3, T5 and T7 also give back (CAM-003).
     */
    public record HeldItem(UUID customerId, UUID campaignId, UUID productId, int quantity) {
    }

    private static HeldItem heldItem(ResultSet rs, int rowNum) throws SQLException {
        return new HeldItem(rs.getObject("customer_id", UUID.class), rs.getObject("campaign_id", UUID.class),
                rs.getObject("product_id", UUID.class), rs.getInt("quantity"));
    }

    private record StoredRow(UUID id, UUID campaignId, ReservationStatus status, Instant expiresAt,
            StoredItem item) {
    }
}
