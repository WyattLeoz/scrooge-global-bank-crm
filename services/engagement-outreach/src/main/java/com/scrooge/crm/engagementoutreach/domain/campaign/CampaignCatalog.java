package com.scrooge.crm.engagementoutreach.domain.campaign;

import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.CriteriaParser;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.CriteriaSpec;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.ProductFitRule;
import java.util.Comparator;
import java.util.List;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * ACTIVE campaigns with their criteria already parsed, cached in-process (spec §24.2): every
 * recompute needs them, and they change only on admin writes. Evicted on every campaign write
 * on this replica; the 60 s TTL bounds how stale another replica can be. Queues and
 * authorization are never cached.
 */
@Component
public class CampaignCatalog {

    public static final String CACHE = "activeCampaigns";

    private final CampaignRepository campaigns;
    private final CacheManager cacheManager;

    public CampaignCatalog(CampaignRepository campaigns, CacheManager cacheManager) {
        this.campaigns = campaigns;
        this.cacheManager = cacheManager;
    }

    /** ACTIVE campaigns in id order. Callers still check the dates against today. */
    @Cacheable(value = CACHE, condition = "!@outreachEntity.integrated()", key = "@outreachEntity.entity()")
    public List<ParsedCampaign> active() {
        return campaigns.findByStatus(CampaignStatus.ACTIVE).stream()
                .sorted(Comparator.comparing(Campaign::getCampaignId))
                .map(ParsedCampaign::of)
                .toList();
    }

    /**
     * Call after any campaign write. Clears now, so the rest of this transaction sees the change,
     * and again when the transaction ends, so a view cached mid-transaction (possibly of a write
     * that then rolls back) does not outlive it. Clears through the {@link CacheManager} rather
     * than {@code @CacheEvict}, so it works when called from inside this class too.
     */
    @org.springframework.beans.factory.annotation.Autowired
    private com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity entity;

    public void evict() {
        if (entity.integrated() && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { clear(); }
            });
            return;
        }
        clear();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    clear();
                }
            });
        }
    }

    private void clear() {
        Cache cache = cacheManager.getCache(CACHE);
        if (cache != null) {
            cache.clear();
        }
    }

    /** A campaign with its criteria and product fit parsed once. */
    public record ParsedCampaign(Campaign campaign, CriteriaSpec criteria, List<ProductFitRule> productFit) {

        public static ParsedCampaign of(Campaign campaign) {
            return new ParsedCampaign(campaign, CriteriaParser.parse(campaign.getCriteria()),
                    CriteriaParser.parseProductFit(campaign.getProductFit()));
        }
    }
}
