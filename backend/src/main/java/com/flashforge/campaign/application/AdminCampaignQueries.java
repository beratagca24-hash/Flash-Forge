package com.flashforge.campaign.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.flashforge.campaign.domain.EffectiveStatus;
import com.flashforge.campaign.infrastructure.CampaignListRepository;
import com.flashforge.campaign.infrastructure.CampaignListRepository.ListedCampaign;
import com.flashforge.operations.application.StatusCounts;
import com.flashforge.shared.query.ListDefinition;
import com.flashforge.shared.query.ListParameters;
import com.flashforge.shared.query.PageView;
import com.flashforge.shared.query.SortOrder;
import com.flashforge.shared.time.DatabaseClock;

/**
 * The Admin campaign list ({@code GET /admin/campaigns}). No lock is taken. It filters by the effective status, which
 * is what an administrator sees, not by the stored one: a published campaign whose time is over is {@code ENDED}.
 */
@Service
public class AdminCampaignQueries implements StatusCounts {

    static final String EFFECTIVE_STATUS = "effectiveStatus";

    /** Filter, sort fields and default order of {@code GET /admin/campaigns}. */
    static final ListDefinition LIST = new ListDefinition(Set.of(EFFECTIVE_STATUS),
            CampaignListRepository.SORT_COLUMNS.keySet(), SortOrder.descending("createdAt"));

    private final CampaignListRepository campaigns;
    private final DatabaseClock clock;

    public AdminCampaignQueries(CampaignListRepository campaigns, DatabaseClock clock) {
        this.campaigns = campaigns;
        this.clock = clock;
    }

    /**
     * One page of campaigns. The page and the total are two reads of one snapshot (ADR-011, 22.12.2026 addendum); the
     * clock is read once, so the filter, the total and the status shown agree.
     *
     * @param query the request's query parameters
     * @throws com.flashforge.shared.error.InvalidRequestException if a parameter breaks a rule
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<AdminCampaignListItemView> list(Map<String, List<String>> query) {
        ListParameters parameters = ListParameters.parse(query, LIST);
        EffectiveStatus status = parameters.enumValue(EFFECTIVE_STATUS, EffectiveStatus.class).orElse(null);
        Instant now = clock.now();
        List<AdminCampaignListItemView> items = campaigns
                .findPage(status, now, parameters.sort(), parameters.size(), parameters.offset()).stream()
                .map(row -> view(row, now))
                .toList();
        return PageView.of(items, parameters, campaigns.count(status, now));
    }

    @Override
    public Subject subject() {
        return Subject.CAMPAIGNS;
    }

    @Override
    public Map<EffectiveStatus, Long> countByStatus(Instant now) {
        return campaigns.countByEffectiveStatus(now);
    }

    private static AdminCampaignListItemView view(ListedCampaign row, Instant now) {
        return new AdminCampaignListItemView(row.id(), row.name(), row.startsAt(), row.endsAt(), row.status(),
                EffectiveStatus.of(row.status(), row.startsAt(), row.endsAt(), now), row.createdAt(),
                row.updatedAt());
    }
}
