package com.scrooge.crm.engagementoutreach.domain.admin;

import com.scrooge.crm.engagementoutreach.domain.attempt.FieldViolation;
import com.scrooge.crm.engagementoutreach.domain.campaign.Campaign;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignCatalog;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignKind;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignRepository;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignStatus;
import com.scrooge.crm.engagementoutreach.domain.campaign.MembershipStatus;
import com.scrooge.crm.engagementoutreach.domain.campaign.Product;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.CriteriaException;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.CriteriaParser;
import com.scrooge.crm.engagementoutreach.domain.event.DomainEventPublisher;
import com.scrooge.crm.engagementoutreach.domain.event.EventType;
import com.scrooge.crm.engagementoutreach.domain.membership.MembershipService;
import com.scrooge.crm.engagementoutreach.domain.queue.CampaignNotFoundException;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * Campaign management for admins (spec §10 admin, FR-7): create, edit, and move through the
 * lifecycle DRAFT → ACTIVE ⇄ PAUSED → ENDED. Every write evicts the campaign cache, publishes
 * CAMPAIGN_CHANGED, and recomputes memberships when the campaign is (or becomes) ACTIVE.
 */
@Service
@com.scrooge.crm.engagementoutreach.domain.scope.PublishedOperation
public class CampaignAdminService {

    private final com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity entity;
    private static final Map<CampaignStatus, Set<CampaignStatus>> TRANSITIONS = Map.of(
            CampaignStatus.DRAFT, EnumSet.of(CampaignStatus.ACTIVE),
            CampaignStatus.ACTIVE, EnumSet.of(CampaignStatus.PAUSED, CampaignStatus.ENDED),
            CampaignStatus.PAUSED, EnumSet.of(CampaignStatus.ACTIVE, CampaignStatus.ENDED),
            CampaignStatus.ENDED, EnumSet.noneOf(CampaignStatus.class));

    private final CampaignRepository campaigns;
    private final CampaignCatalog catalog;
    private final MembershipService memberships;
    private final PopulationPort population;
    private final DomainEventPublisher events;
    private final BusinessCalendar calendar;

    public CampaignAdminService(CampaignRepository campaigns, CampaignCatalog catalog, MembershipService memberships,
            PopulationPort population, DomainEventPublisher events, BusinessCalendar calendar,
            com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity entity) {
        this.entity = entity;
        this.campaigns = campaigns;
        this.catalog = catalog;
        this.memberships = memberships;
        this.population = population;
        this.events = events;
        this.calendar = calendar;
    }

    /** The editable part of a campaign, as an admin submits it. */
    public record Definition(String name, String description, CampaignKind kind, Product product, LocalDate startDate,
            LocalDate endDate, int attemptCap, JsonNode criteria, JsonNode productFit, BigDecimal controlShare) {
    }

    /** @param replayed true when the Idempotency-Key had already created this campaign */
    public record Created(Campaign campaign, boolean replayed) {
    }

    /**
     * @param changed false when the campaign was already in the requested status (a no-op)
     * @param membershipCounts the campaign's memberships by status, across all agents
     */
    public record StatusChange(Campaign campaign, boolean changed, Map<MembershipStatus, Integer> membershipCounts) {
    }

    @Transactional(readOnly = true)
    public List<Campaign> all() {
        return campaigns.findAll().stream()
                .sorted((a, b) -> b.getCreatedAt().compareTo(a.getCreatedAt()))
                .toList();
    }

    @Transactional(readOnly = true)
    public Campaign get(UUID campaignId) {
        return campaigns.findById(campaignId).orElseThrow(() -> new CampaignNotFoundException(campaignId));
    }

    @Transactional(readOnly = true)
    public Map<MembershipStatus, Integer> membershipCounts(UUID campaignId) {
        get(campaignId);
        return population.statusCounts(campaignId);
    }

    /**
     * Creates a DRAFT. The id is derived from the caller and their Idempotency-Key, so a retry
     * finds the campaign it already created instead of making a second one.
     */
    @Transactional
    public Created create(String callerId, Definition definition, String idempotencyKey) {
        UUID campaignId = UUID.nameUUIDFromBytes(((entity.integrated() ? "campaign:" + entity.entity() + ":" : "campaign:") + callerId + ":" + idempotencyKey)
                .getBytes(StandardCharsets.UTF_8));
        var existing = campaigns.findById(campaignId);
        if (existing.isPresent()) {
            return new Created(existing.get(), true);
        }
        if (campaigns.existsById(campaignId)) throw new CampaignNotFoundException(campaignId);
        if (entity.integrated()) {
            // Preserve retries of drafts created before the entity-scoped namespace was introduced.
            UUID legacyId = UUID.nameUUIDFromBytes(("campaign:" + callerId + ":" + idempotencyKey)
                    .getBytes(StandardCharsets.UTF_8));
            var legacy = campaigns.findById(legacyId);
            if (legacy.isPresent()) return new Created(legacy.get(), true);
            if (campaigns.existsById(legacyId)) throw new CampaignNotFoundException(legacyId);
        }
        validate(definition, null);
        Instant now = calendar.now();
        Campaign campaign = campaigns.saveAndFlush(new Campaign(campaignId, entity.entity(), definition.name(),
                definition.description(), definition.kind(), definition.product(), CampaignStatus.DRAFT,
                definition.startDate(), definition.endDate(), definition.attemptCap(), definition.criteria(),
                productFitOrEmpty(definition), controlShare(definition), callerId, now));
        catalog.evict();
        publish(campaign, callerId, Map.of("change", "CREATED", "name", campaign.getName(), "kind", campaign.getKind(),
                "status", campaign.getStatus()));
        return new Created(campaign, false);
    }

    /**
     * Full replacement, guarded by {@code recordVersion}. Editing an ACTIVE campaign's criteria
     * recomputes its memberships straight away.
     */
    @Transactional
    public Campaign update(String callerId, UUID campaignId, Definition definition, long expectedVersion) {
        Campaign campaign = get(campaignId);
        if (campaign.getRecordVersion() != expectedVersion) {
            throw new StaleVersionException(expectedVersion, campaign.getRecordVersion());
        }
        if (campaign.getStatus() == CampaignStatus.ENDED) {
            throw new AdminValidationException("status", "An ended campaign cannot be edited");
        }
        validate(definition, campaign);
        Map<String, Object> before = snapshot(campaign);
        campaign.replace(definition.name(), definition.description(), definition.kind(), definition.product(),
                definition.startDate(), definition.endDate(), definition.attemptCap(), definition.criteria(),
                productFitOrEmpty(definition), controlShare(definition), calendar.now());
        campaigns.saveAndFlush(campaign);
        catalog.evict();
        if (campaign.getStatus() == CampaignStatus.ACTIVE) {
            memberships.recomputeForCampaign(campaignId, calendar.now());
        }
        Map<String, Object> after = snapshot(campaign);
        Map<String, Object> changes = new LinkedHashMap<>();
        before.forEach((field, value) -> {
            if (!Objects.equals(value, after.get(field))) {
                changes.put(field, Map.of("before", String.valueOf(value), "after", String.valueOf(after.get(field))));
            }
        });
        publish(campaign, callerId, Map.of("change", "UPDATED", "fields", changes));
        return campaign;
    }

    /** ACTIVE, PAUSED or ENDED. Asking for the current status again changes nothing. */
    @Transactional
    public StatusChange changeStatus(String callerId, UUID campaignId, CampaignStatus target) {
        Campaign campaign = get(campaignId);
        CampaignStatus from = campaign.getStatus();
        if (from == target) {
            return new StatusChange(campaign, false, population.statusCounts(campaignId));
        }
        if (!TRANSITIONS.get(from).contains(target)) {
            throw new IllegalCampaignTransitionException(from, target);
        }
        Instant now = calendar.now();
        if (target == CampaignStatus.ACTIVE && campaign.getEndDate() != null
                && campaign.getEndDate().isBefore(calendar.dateOf(now))) {
            throw new AdminValidationException("endDate", "The campaign's end date has passed");
        }
        campaign.changeStatus(target, now);
        campaigns.saveAndFlush(campaign);
        catalog.evict();
        if (target == CampaignStatus.ACTIVE) {
            memberships.recomputeForCampaign(campaignId, now);
        }
        publish(campaign, callerId, Map.of("change", "STATUS_CHANGED", "from", from, "to", target));
        // The counts are read with JDBC: flush the recomputed memberships first so it sees them.
        campaigns.flush();
        return new StatusChange(campaign, true, population.statusCounts(campaignId));
    }

    public record WithCounts(Campaign campaign, Map<MembershipStatus, Integer> membershipCounts) { }
    public record CreatedWithCounts(Campaign campaign, boolean replayed, Map<MembershipStatus, Integer> membershipCounts) { }
    @Transactional(readOnly = true)
    public List<WithCounts> allWithCounts() {
        return all().stream().map(c -> new WithCounts(c, membershipCounts(c.getCampaignId()))).toList();
    }
    @Transactional(readOnly = true)
    public WithCounts getWithCounts(UUID campaignId) {
        return new WithCounts(get(campaignId), membershipCounts(campaignId));
    }
    @Transactional
    public CreatedWithCounts createWithCounts(String callerId, Definition definition, String idempotencyKey) {
        var created = create(callerId, definition, idempotencyKey);
        return new CreatedWithCounts(created.campaign(), created.replayed(), membershipCounts(created.campaign().getCampaignId()));
    }
    @Transactional
    public WithCounts updateWithCounts(String callerId, UUID campaignId, Definition definition, long expectedVersion) {
        var campaign = update(callerId, campaignId, definition, expectedVersion);
        campaigns.flush();
        return new WithCounts(campaign, membershipCounts(campaignId));
    }

    /**
     * The rules a definition must meet. Criteria and product fit are parsed here, so a mistake
     * comes back as a 400 with a JSON pointer into the request body.
     */
    void validate(Definition definition, Campaign existing) {
        List<FieldViolation> violations = new ArrayList<>();
        if (definition.kind() == CampaignKind.SALES && definition.product() == null) {
            violations.add(new FieldViolation("product", "A sales campaign needs a product"));
        }
        if (definition.kind() == CampaignKind.LIFECYCLE && definition.product() != null) {
            violations.add(new FieldViolation("product", "A lifecycle campaign has no product"));
        }
        if (definition.kind() == CampaignKind.SALES && definition.endDate() == null) {
            violations.add(new FieldViolation("endDate", "A sales campaign needs an end date"));
        }
        if (definition.endDate() != null && definition.endDate().isBefore(definition.startDate())) {
            violations.add(new FieldViolation("endDate", "Cannot be before the start date"));
        }
        if (existing != null && existing.getStatus() != CampaignStatus.DRAFT && existing.getKind() != definition.kind()) {
            violations.add(new FieldViolation("kind", "Only a draft campaign can change kind"));
        }
        if (!violations.isEmpty()) {
            throw new AdminValidationException(violations);
        }
        try {
            CriteriaParser.parse(definition.criteria());
        } catch (CriteriaException e) {
            throw new CriteriaException("/criteria" + e.pointer(), e.getMessage());
        }
        try {
            CriteriaParser.parseProductFit(productFitOrEmpty(definition));
        } catch (CriteriaException e) {
            throw new CriteriaException("/productFit" + e.pointer(), e.getMessage());
        }
    }

    private void publish(Campaign campaign, String callerId, Map<String, Object> details) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("campaignId", campaign.getCampaignId());
        payload.putAll(details);
        events.publish(EventType.CAMPAIGN_CHANGED, null, callerId, payload);
    }

    /** The fields an edit can change, for the before/after in the audit event. */
    private static Map<String, Object> snapshot(Campaign c) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("name", c.getName());
        fields.put("description", c.getDescription());
        fields.put("kind", c.getKind());
        fields.put("product", c.getProduct());
        fields.put("startDate", c.getStartDate());
        fields.put("endDate", c.getEndDate());
        fields.put("attemptCap", c.getAttemptCap());
        fields.put("criteria", c.getCriteria().toString());
        fields.put("productFit", c.getProductFit().toString());
        fields.put("controlShare", c.getControlShare().stripTrailingZeros().toPlainString());
        return fields;
    }

    private static JsonNode productFitOrEmpty(Definition definition) {
        return definition.productFit() == null
                ? tools.jackson.databind.node.JsonNodeFactory.instance.arrayNode()
                : definition.productFit();
    }

    private static BigDecimal controlShare(Definition definition) {
        return definition.controlShare() == null ? BigDecimal.ZERO : definition.controlShare();
    }
}
