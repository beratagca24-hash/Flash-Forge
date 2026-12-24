package com.flashforge.campaign.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.flashforge.campaign.domain.CampaignOffer;
import com.flashforge.campaign.domain.CampaignStatus;
import com.flashforge.shared.query.SortOrder;
import com.flashforge.shared.query.SqlConditions;

/**
 * Storefront reads of {@code campaigns} and {@code campaign_products} (CAM-004): never a draft, without locks; joins
 * the caller's read-only transaction. SQL is built only from the fragments below; values are bound.
 */
@Repository
public class StorefrontCampaignRepository {

    /** API sort field → column: the allowlist of {@code sort} for the active campaigns. */
    public static final Map<String, String> SORT_COLUMNS = Map.of(
            "endsAt", "ends_at",
            "startsAt", "starts_at",
            "name", "name");

    /**
     * {@code effectiveStatus = ACTIVE} ({@code Architecture.md} §6.11), compared with one database clock instant
     * bound as {@code :now}, so that the page and the total agree on which campaigns are active.
     */
    private static final String ACTIVE = " WHERE status = 'PUBLISHED' AND starts_at <= :now AND :now < ends_at";

    private static final String COLUMNS = "id, name, starts_at, ends_at, status";

    private final JdbcClient jdbcClient;

    public StorefrontCampaignRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /** @param now the database clock, read once for the whole list */
    public List<StoredCampaign> findActivePage(Instant now, SortOrder sort, int limit, long offset) {
        return jdbcClient.sql("SELECT " + COLUMNS + " FROM campaigns" + ACTIVE
                        + SqlConditions.orderBy(sort, SORT_COLUMNS, "id") + " LIMIT :limit OFFSET :offset")
                .param("now", utc(now))
                .param("limit", limit)
                .param("offset", offset)
                .query((rs, rowNum) -> campaign(rs))
                .list();
    }

    /** @param now the same instant as for {@link #findActivePage} */
    public long countActive(Instant now) {
        return jdbcClient.sql("SELECT count(*) FROM campaigns" + ACTIVE)
                .param("now", utc(now))
                .query(Long.class)
                .single();
    }

    /** Empty if there is no such campaign or it is a draft: customers never see a draft (C-05). */
    public Optional<StoredCampaign> findVisible(UUID campaignId) {
        return jdbcClient.sql("SELECT " + COLUMNS + " FROM campaigns WHERE id = :id AND status <> 'DRAFT'")
                .param("id", campaignId)
                .query((rs, rowNum) -> campaign(rs))
                .optional();
    }

    /** The offers of all the given campaigns in one query (no query per campaign). */
    public List<CampaignOffer> findOffers(Collection<UUID> campaignIds) {
        if (campaignIds.isEmpty()) {
            return List.of();
        }
        return jdbcClient.sql("""
                        SELECT campaign_id, product_id, sale_price, max_quantity_per_customer
                          FROM campaign_products
                         WHERE campaign_id IN (:ids)
                        """)
                .param("ids", List.copyOf(campaignIds))
                .query((rs, rowNum) -> new CampaignOffer(rs.getObject("campaign_id", UUID.class),
                        rs.getObject("product_id", UUID.class), rs.getBigDecimal("sale_price"),
                        rs.getObject("max_quantity_per_customer", Integer.class)))
                .list();
    }

    private static StoredCampaign campaign(ResultSet rs) throws SQLException {
        return new StoredCampaign(rs.getObject("id", UUID.class), rs.getString("name"),
                rs.getObject("starts_at", OffsetDateTime.class).toInstant(),
                rs.getObject("ends_at", OffsetDateTime.class).toInstant(),
                CampaignStatus.valueOf(rs.getString("status")));
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    public record StoredCampaign(UUID id, String name, Instant startsAt, Instant endsAt, CampaignStatus status) {
    }
}
