package com.scrooge.crm.engagementoutreach.api.dto;

import com.scrooge.crm.engagementoutreach.domain.admin.CampaignAdminService.Definition;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignKind;
import com.scrooge.crm.engagementoutreach.domain.campaign.Product;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import tools.jackson.databind.JsonNode;

/**
 * Body of {@code POST /campaigns} and {@code PUT /campaigns/{id}}. Criteria and product fit use the
 * criteria language (spec §8.1); a mistake is a 400 with a JSON pointer such as
 * {@code /criteria/all/0/field}.
 *
 * @param recordVersion required on PUT: the version the edit is based on
 */
public record CampaignDefinitionRequest(
        @NotBlank @Size(max = 120) String name,
        @Size(max = 500) String description,
        @NotNull CampaignKind kind,
        Product product,
        @NotNull LocalDate startDate,
        LocalDate endDate,
        @NotNull @Min(1) @Max(10) Integer attemptCap,
        @NotNull JsonNode criteria,
        JsonNode productFit,
        @DecimalMin("0") @DecimalMax("0.5") BigDecimal controlShare,
        Long recordVersion) {

    public Definition toDefinition() {
        return new Definition(name.strip(), description, kind, product, startDate, endDate, attemptCap, criteria,
                productFit, controlShare);
    }
}
