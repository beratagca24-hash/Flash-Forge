package com.flashforge.campaign.application;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.flashforge.campaign.domain.CampaignNotFoundException;
import com.flashforge.campaign.domain.CampaignOffer;
import com.flashforge.campaign.domain.EffectiveStatus;
import com.flashforge.campaign.infrastructure.StorefrontCampaignRepository;
import com.flashforge.campaign.infrastructure.StorefrontCampaignRepository.StoredCampaign;
import com.flashforge.catalog.application.ProductCatalog;
import com.flashforge.catalog.domain.ProductListing;
import com.flashforge.shared.query.ListDefinition;
import com.flashforge.shared.query.ListParameters;
import com.flashforge.shared.query.PageView;
import com.flashforge.shared.query.SortOrder;
import com.flashforge.shared.time.DatabaseClock;

/**
 * The storefront campaign views (CAM-004, {@code ApiSpecification.md} §4.3, §4.4). A draft is never visible (C-05);
 * the effective status comes from the database clock (ADR-009); an offer whose product customers do not see
 * (inactive or archived) is left out, as the product itself is (CAT-002). No lock is taken; no session is needed.
 *
 * <p>Each view reads campaigns, offers and product listings (catalog module) in a read-only REPEATABLE READ
 * transaction, so they come from one snapshot; the clock is read once, at its start, and used both to select the
 * active campaigns and to derive the status shown (ADR-011, 22.12.2026 addendum).
 */
@Service
public class StorefrontCampaignQueries {

    /** No filters; sort fields and default order of {@code GET /campaigns/active}: the soonest end first. */
    static final ListDefinition LIST = new ListDefinition(Set.of(),
            StorefrontCampaignRepository.SORT_COLUMNS.keySet(), SortOrder.ascending("endsAt"));

    private static final Comparator<StorefrontCampaignView.Offer> OFFER_ORDER =
            Comparator.comparing(StorefrontCampaignView.Offer::name)
                    .thenComparing(StorefrontCampaignView.Offer::productId);

    private final StorefrontCampaignRepository campaigns;
    private final ProductCatalog productCatalog;
    private final DatabaseClock clock;

    public StorefrontCampaignQueries(StorefrontCampaignRepository campaigns, ProductCatalog productCatalog,
            DatabaseClock clock) {
        this.campaigns = campaigns;
        this.productCatalog = productCatalog;
        this.clock = clock;
    }

    /**
     * One page of the campaigns whose effective status is {@code ACTIVE}, each with its visible offers.
     *
     * @param query the request's query parameters ({@code page}, {@code size}, {@code sort})
     * @throws com.flashforge.shared.error.InvalidRequestException if a parameter breaks a rule
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<StorefrontCampaignView> active(Map<String, List<String>> query) {
        ListParameters parameters = ListParameters.parse(query, LIST);
        Instant now = clock.now();
        List<StoredCampaign> page = campaigns.findActivePage(now, parameters.sort(), parameters.size(),
                parameters.offset());
        long total = campaigns.countActive(now);
        return PageView.of(views(page, now), parameters, total);
    }

    /**
     * A published or ended campaign with its visible offers; {@code effectiveStatus} is {@code SCHEDULED},
     * {@code ACTIVE} or {@code ENDED}.
     *
     * @throws CampaignNotFoundException if there is no such campaign or it is a draft
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public StorefrontCampaignView find(UUID campaignId) {
        Instant now = clock.now();
        StoredCampaign campaign = campaigns.findVisible(campaignId)
                .orElseThrow(() -> new CampaignNotFoundException(campaignId));
        return views(List.of(campaign), now).getFirst();
    }

    /** Two more queries for the whole page, whatever its size: the offers, then the product listings. */
    private List<StorefrontCampaignView> views(List<StoredCampaign> page, Instant now) {
        List<CampaignOffer> offers = campaigns.findOffers(page.stream().map(StoredCampaign::id).toList());
        Map<UUID, ProductListing> products = productCatalog.visibleListings(
                offers.stream().map(CampaignOffer::productId).collect(Collectors.toSet()));
        Map<UUID, List<StorefrontCampaignView.Offer>> offersByCampaign = offers.stream()
                .filter(offer -> products.containsKey(offer.productId()))
                .collect(Collectors.groupingBy(CampaignOffer::campaignId,
                        Collectors.mapping(offer -> offer(offer, products.get(offer.productId())),
                                Collectors.toList())));
        return page.stream().map(campaign -> {
            EffectiveStatus status = EffectiveStatus.of(campaign.status(), campaign.startsAt(), campaign.endsAt(),
                    now);
            List<StorefrontCampaignView.Offer> campaignOffers = offersByCampaign
                    .getOrDefault(campaign.id(), List.of()).stream().sorted(OFFER_ORDER).toList();
            return new StorefrontCampaignView(campaign.id(), campaign.name(), campaign.startsAt(),
                    campaign.endsAt(), status, campaignOffers);
        }).toList();
    }

    private static StorefrontCampaignView.Offer offer(CampaignOffer offer, ProductListing product) {
        return new StorefrontCampaignView.Offer(product.id(), product.sku(), product.name(), product.unitPrice(),
                offer.salePrice(), product.currency(), offer.maxQuantityPerCustomer());
    }
}
