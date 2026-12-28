package com.flashforge.campaign.infrastructure;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.flashforge.campaign.domain.CampaignStatus;
import com.flashforge.campaign.domain.EffectiveStatus;
import com.flashforge.shared.query.SortOrder;
import com.flashforge.shared.query.SqlConditions;
import com.flashforge.shared.query.SqlStatusCounts;

/**
 * The Admin campaign list ({@code GET /admin/campaigns}): reads {@code campaigns} in every status without locks and
 * joins the caller's read-only transaction. SQL is built only from the fragments below; values are bound.
 */
@Repository
public class CampaignListRepository {

    /** API sort field → column: the allowlist of {@code sort}. */
    public static final Map<String, String> SORT_COLUMNS = Map.of(
            "createdAt", "created_at",
            "updatedAt", "updated_at",
            "startsAt", "starts_at",
            "endsAt", "ends_at",
            "name", "name");

    /** {@link EffectiveStatus#of} in SQL, at the database clock instant bound as {@code :now}. */
    private static final String EFFECTIVE_STATUS = """
            CASE WHEN status <> 'PUBLISHED' THEN status
                 WHEN :now < starts_at THEN 'SCHEDULED'
                 WHEN :now < ends_at THEN 'ACTIVE'
                 ELSE 'ENDED' END""";

    private final JdbcClient jdbcClient;

    public CampaignListRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /** @param effectiveStatus {@code null}: no condition; @param now the database clock, read once per list */
    public List<ListedCampaign> findPage(EffectiveStatus effectiveStatus, Instant now, SortOrder sort, int limit,
            long offset) {
        SqlConditions conditions = conditions(effectiveStatus);
        return jdbcClient.sql("SELECT id, name, starts_at, ends_at, status, created_at, updated_at FROM campaigns"
                        + conditions.where() + SqlConditions.orderBy(sort, SORT_COLUMNS, "id")
                        + " LIMIT :limit OFFSET :offset")
                .params(conditions.parameters())
                .param("now", utc(now))
                .param("limit", limit)
                .param("offset", offset)
                .query((rs, rowNum) -> new ListedCampaign(rs.getObject("id", UUID.class), rs.getString("name"),
                        rs.getObject("starts_at", OffsetDateTime.class).toInstant(),
                        rs.getObject("ends_at", OffsetDateTime.class).toInstant(),
                        CampaignStatus.valueOf(rs.getString("status")),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                        rs.getObject("updated_at", OffsetDateTime.class).toInstant()))
                .list();
    }

    /** With the same arguments as {@link #findPage}. */
    public long count(EffectiveStatus effectiveStatus, Instant now) {
        SqlConditions conditions = conditions(effectiveStatus);
        return jdbcClient.sql("SELECT count(*) FROM campaigns" + conditions.where())
                .params(conditions.parameters())
                .param("now", utc(now))
                .query(Long.class)
                .single();
    }

    /** How many campaigns have each effective status at {@code now}, for the operations summary. */
    public Map<EffectiveStatus, Long> countByEffectiveStatus(Instant now) {
        return SqlStatusCounts.withZeros(EffectiveStatus.class, jdbcClient
                .sql("SELECT " + EFFECTIVE_STATUS + " AS effective_status, count(*) AS total FROM campaigns GROUP BY 1")
                .param("now", utc(now))
                .query((rs, rowNum) -> Map.entry(EffectiveStatus.valueOf(rs.getString("effective_status")),
                        rs.getLong("total")))
                .list());
    }

    private static SqlConditions conditions(EffectiveStatus effectiveStatus) {
        SqlConditions conditions = new SqlConditions();
        if (effectiveStatus != null) {
            conditions.add(EFFECTIVE_STATUS + " = :effectiveStatus", "effectiveStatus", effectiveStatus);
        }
        return conditions;
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    /** A campaign as stored. */
    public record ListedCampaign(UUID id, String name, Instant startsAt, Instant endsAt, CampaignStatus status,
            Instant createdAt, Instant updatedAt) {
    }
}
