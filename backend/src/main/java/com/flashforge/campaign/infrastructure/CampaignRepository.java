package com.flashforge.campaign.infrastructure;

import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.flashforge.campaign.domain.Campaign;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;

/** JPA access to {@code campaigns}; joins the caller's transaction. */
@Repository
public class CampaignRepository {

    @PersistenceContext
    private EntityManager entityManager;

    private final JdbcClient jdbcClient;

    public CampaignRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public void add(Campaign campaign) {
        entityManager.persist(campaign);
        entityManager.flush();
    }

    /** Reads the row without a lock. */
    public Optional<Campaign> find(UUID campaignId) {
        return Optional.ofNullable(entityManager.find(Campaign.class, campaignId));
    }

    /** Reads and locks the row ({@code FOR UPDATE}), so that two transitions cannot interleave. */
    public Optional<Campaign> findForUpdate(UUID campaignId) {
        return Optional.ofNullable(entityManager.find(Campaign.class, campaignId, LockModeType.PESSIMISTIC_WRITE));
    }

    /** Writes pending entity changes, so that they run before later JDBC statements of the transaction. */
    public void flush() {
        entityManager.flush();
    }

    public boolean hasProducts(UUID campaignId) {
        return jdbcClient.sql("SELECT EXISTS (SELECT 1 FROM campaign_products WHERE campaign_id = :id)")
                .param("id", campaignId)
                .query(Boolean.class)
                .single();
    }
}
