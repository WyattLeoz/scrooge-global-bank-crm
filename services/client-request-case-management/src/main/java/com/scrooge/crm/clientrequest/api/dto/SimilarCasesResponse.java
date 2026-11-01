package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.CaseRequirement;
import com.scrooge.crm.clientrequest.domain.CaseStatus;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.RequirementStatus;
import com.scrooge.crm.clientrequest.domain.SimilarCases;
import java.time.Instant;
import java.util.List;

/**
 * How the agent's closed cases in this category ended. Fixed fields only: no case details, notes or email text.
 *
 * @param typicalHours the median hours from opening to completion; null when none was completed
 */
public record SimilarCasesResponse(int completed, int rejected, Long typicalHours, List<ChecklistCount> checklist, List<SimilarCase> closest) {

    public static SimilarCasesResponse from(SimilarCases similar) {
        return new SimilarCasesResponse(
            similar.completed(),
            similar.rejected(),
            similar.typicalTime() == null ? null : similar.typicalTime().toHours(),
            similar.checklist().stream()
                .map(c -> new ChecklistCount(c.code(), c.code().label(), c.received(), c.notApplicable(), c.completed()))
                .toList(),
            similar.closest().stream().map(SimilarCase::from).toList());
    }

    public record ChecklistCount(RequirementCode code, String label, int received, int notApplicable, int of) {
    }

    /** @param inCommon what it shares with the case being worked on; empty when it is listed for being recent */
    public record SimilarCase(String caseNumber, CaseStatus outcome, Instant openedAt, Instant closedAt, long hoursTaken,
                              List<Item> checklist, List<String> inCommon) {

        static SimilarCase from(SimilarCases.Similar s) {
            return new SimilarCase(s.requestCase().caseNumber(), s.requestCase().status(), s.requestCase().createdAt(), s.closedAt(),
                s.took().toHours(), s.checklist().stream().map(Item::from).toList(), s.inCommon());
        }
    }

    public record Item(RequirementCode code, String label, RequirementStatus status) {

        static Item from(CaseRequirement r) {
            return new Item(r.code(), r.code().label(), r.status());
        }
    }
}
