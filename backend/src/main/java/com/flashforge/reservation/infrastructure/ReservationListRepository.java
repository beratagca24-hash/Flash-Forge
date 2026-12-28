package com.flashforge.reservation.infrastructure;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.flashforge.reservation.domain.ReservationStatus;
import com.flashforge.shared.query.SortOrder;
import com.flashforge.shared.query.SqlConditions;
import com.flashforge.shared.query.SqlStatusCounts;

/**
 * The Admin reservation list ({@code GET /admin/reservations}, OPS-001): reads {@code reservations} and
 * {@code reservation_items} without locks and joins the caller's read-only transaction. SQL is built only from the
 * fragments below; values are bound.
 *
 * <p>In the MVP a reservation has exactly one item ({@code uq_reservation_items_reservation}), so the join yields one
 * row per reservation. Multi-item reservations would need this list redesigned.
 */
@Repository
public class ReservationListRepository {

    /** API sort field → column: the allowlist of {@code sort}. */
    public static final Map<String, String> SORT_COLUMNS = Map.of(
            "createdAt", "r.created_at",
            "updatedAt", "r.updated_at",
            "expiresAt", "r.expires_at");

    private static final String FROM = """
             FROM reservations r
             JOIN reservation_items ri ON ri.reservation_id = r.id""";

    private final JdbcClient jdbcClient;

    public ReservationListRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public List<ListedReservation> findPage(Filter filter, SortOrder sort, int limit, long offset) {
        SqlConditions conditions = conditions(filter);
        return jdbcClient.sql("""
                        SELECT r.id, r.customer_id, r.campaign_id, r.status, r.expires_at, r.created_at, r.updated_at,
                               ri.product_id, ri.quantity, ri.unit_price, ri.currency
                        """ + FROM + conditions.where() + SqlConditions.orderBy(sort, SORT_COLUMNS, "r.id")
                        + " LIMIT :limit OFFSET :offset")
                .params(conditions.parameters())
                .param("limit", limit)
                .param("offset", offset)
                .query((rs, rowNum) -> new ListedReservation(rs.getObject("id", UUID.class),
                        rs.getObject("customer_id", UUID.class), rs.getObject("campaign_id", UUID.class),
                        ReservationStatus.valueOf(rs.getString("status")), instant(rs.getObject("expires_at",
                                OffsetDateTime.class)),
                        rs.getObject("product_id", UUID.class), rs.getInt("quantity"), rs.getBigDecimal("unit_price"),
                        rs.getString("currency"), instant(rs.getObject("created_at", OffsetDateTime.class)),
                        instant(rs.getObject("updated_at", OffsetDateTime.class))))
                .list();
    }

    public long count(Filter filter) {
        SqlConditions conditions = conditions(filter);
        return jdbcClient.sql("SELECT count(*)" + FROM + conditions.where())
                .params(conditions.parameters())
                .query(Long.class)
                .single();
    }

    /** How many rows are in each status, for the operations summary. */
    public Map<ReservationStatus, Long> countByStatus() {
        return SqlStatusCounts.of(jdbcClient, "reservations", ReservationStatus.class);
    }

    private static SqlConditions conditions(Filter filter) {
        SqlConditions conditions = new SqlConditions();
        if (filter.status() != null) {
            conditions.add("r.status = :status", "status", filter.status());
        }
        if (filter.customerId() != null) {
            conditions.add("r.customer_id = :customerId", "customerId", filter.customerId());
        }
        if (filter.campaignId() != null) {
            conditions.add("r.campaign_id = :campaignId", "campaignId", filter.campaignId());
        }
        if (filter.productId() != null) {
            conditions.add("ri.product_id = :productId", "productId", filter.productId());
        }
        if (filter.createdFrom() != null) {
            conditions.add("r.created_at >= :createdFrom", "createdFrom", filter.createdFrom());
        }
        if (filter.createdTo() != null) {
            conditions.add("r.created_at < :createdTo", "createdTo", filter.createdTo());
        }
        return conditions;
    }

    private static Instant instant(OffsetDateTime value) {
        return value.toInstant();
    }

    /** Every field may be {@code null}: no condition. {@code createdFrom} is inclusive, {@code createdTo} exclusive. */
    public record Filter(ReservationStatus status, UUID customerId, UUID campaignId, UUID productId,
            Instant createdFrom, Instant createdTo) {
    }

    /** A reservation with its single item, as stored. */
    public record ListedReservation(UUID id, UUID customerId, UUID campaignId, ReservationStatus status,
            Instant expiresAt, UUID productId, int quantity, BigDecimal unitPrice, String currency, Instant createdAt,
            Instant updatedAt) {
    }
}
