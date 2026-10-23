package com.scrooge.crm.engagementoutreach.domain.campaign;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import tools.jackson.databind.JsonNode;

/**
 * A SALES campaign sells one product within fixed dates. A LIFECYCLE campaign has no product and
 * may run indefinitely.
 */
@Entity
@Table(name = "campaign")
public class Campaign {

    @Id
    private UUID campaignId;

    private String legalEntityId;

    private String name;

    private String description;

    @Enumerated(EnumType.STRING)
    private CampaignKind kind;

    /** Required for SALES, absent for LIFECYCLE. */
    @Enumerated(EnumType.STRING)
    private Product product;

    @Enumerated(EnumType.STRING)
    private CampaignStatus status;

    private LocalDate startDate;

    /** {@code null} means always on, which only LIFECYCLE campaigns may be. */
    private LocalDate endDate;

    @JdbcTypeCode(SqlTypes.SMALLINT)
    private int attemptCap;

    /** Eligibility conditions in the criteria language of spec §8.1. */
    @JdbcTypeCode(SqlTypes.JSON)
    private JsonNode criteria;

    /** Rules that add product-fit points to the priority score (spec §8.3). */
    @JdbcTypeCode(SqlTypes.JSON)
    private JsonNode productFit;

    private BigDecimal controlShare;

    private String createdBy;

    private Instant createdAt;

    private Instant updatedAt;

    @Version
    private Long recordVersion;

    protected Campaign() {
    }

    public Campaign(UUID campaignId, String legalEntityId, String name, String description, CampaignKind kind,
            Product product, CampaignStatus status, LocalDate startDate, LocalDate endDate, int attemptCap,
            JsonNode criteria, JsonNode productFit, BigDecimal controlShare, String createdBy, Instant createdAt) {
        this.campaignId = campaignId;
        this.legalEntityId = legalEntityId;
        this.name = name;
        this.description = description;
        this.kind = kind;
        this.product = product;
        this.status = status;
        this.startDate = startDate;
        this.endDate = endDate;
        this.attemptCap = attemptCap;
        this.criteria = criteria;
        this.productFit = productFit;
        this.controlShare = controlShare;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
        this.updatedAt = createdAt;
    }

    /** Replaces the editable definition (PUT). Status and identity are not part of it. */
    public void replace(String name, String description, CampaignKind kind, Product product, LocalDate startDate,
            LocalDate endDate, int attemptCap, JsonNode criteria, JsonNode productFit, BigDecimal controlShare,
            Instant now) {
        this.name = name;
        this.description = description;
        this.kind = kind;
        this.product = product;
        this.startDate = startDate;
        this.endDate = endDate;
        this.attemptCap = attemptCap;
        this.criteria = criteria;
        this.productFit = productFit;
        this.controlShare = controlShare;
        this.updatedAt = now;
    }

    public void changeStatus(CampaignStatus status, Instant now) {
        this.status = status;
        this.updatedAt = now;
    }

    public UUID getCampaignId() {
        return campaignId;
    }

    public String getLegalEntityId() {
        return legalEntityId;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public CampaignKind getKind() {
        return kind;
    }

    public Product getProduct() {
        return product;
    }

    public CampaignStatus getStatus() {
        return status;
    }

    public LocalDate getStartDate() {
        return startDate;
    }

    public LocalDate getEndDate() {
        return endDate;
    }

    public int getAttemptCap() {
        return attemptCap;
    }

    public JsonNode getCriteria() {
        return criteria.deepCopy();
    }

    public JsonNode getProductFit() {
        return productFit.deepCopy();
    }

    public BigDecimal getControlShare() {
        return controlShare;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Long getRecordVersion() {
        return recordVersion;
    }
}
