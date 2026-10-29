package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.documents.DocumentCheckService.DocumentResult;
import com.scrooge.crm.clientrequest.domain.documents.DocumentChecks;
import com.scrooge.crm.clientrequest.domain.documents.DocumentKind;
import com.scrooge.crm.clientrequest.domain.documents.Extraction;
import com.scrooge.crm.clientrequest.domain.documents.ReadingWarning;
import com.scrooge.crm.clientrequest.domain.documents.ReadingStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Every attachment on a case: what was read off it and, for the checklist item it is evidence for, each check. */
public record DocumentChecksResponse(List<Document> documents) {

    /**
     * @param status null when the attachment has not been read
     * @param read     the fields read, for the agent to compare by eye; null when not read
     * @param warnings why the reading should not be taken at face value; empty when there are none or it was not read
     */
    public record Document(UUID attachmentId, String filename, ReadingStatus status, String detail, DocumentKind kind, String kindLabel,
                           RequirementCode requirement, String requirementLabel, Read read, List<Check> checks, String model, Instant readAt,
                           List<Warning> warnings) {
    }

    /** Why a reading should not be taken at face value, with what to tell the agent. */
    public record Warning(ReadingWarning code, String label) {
        static List<Warning> of(List<ReadingWarning> warnings) {
            return warnings.stream().map(w -> new Warning(w, w.label())).toList();
        }
    }

    /** @param requestedAddress the new address and name the client's email asks for, if any; they prefill the profile update */
    public record Read(String issuer, List<String> names, String address, LocalDate issueDate, LocalDate expiryDate, LocalDate periodFrom,
                       LocalDate periodTo, int transactions, String requestedAddress, String requestedName) {
        static Read from(Extraction e) {
            return new Read(e.issuer(), e.names(), e.address(), e.issueDate(), e.expiryDate(), e.periodFrom(), e.periodTo(), e.transactions().size(),
                e.requestedAddress(), e.requestedName());
        }
    }

    public record Check(String rule, String label, DocumentChecks.Outcome outcome, String evidence) {
    }

    public static DocumentChecksResponse from(List<DocumentResult> results) {
        return new DocumentChecksResponse(results.stream().map(r -> {
            var reading = r.reading();
            return new Document(r.attachment().id(), r.attachment().filename(), reading == null ? null : reading.status(),
                reading == null ? null : reading.detail(), r.extraction() == null ? null : r.extraction().kind(),
                r.extraction() == null ? null : r.extraction().kind().label(), r.requirement(),
                r.requirement() == null ? null : r.requirement().label(), r.extraction() == null ? null : Read.from(r.extraction()),
                r.checks().stream().map(c -> new Check(c.rule(), c.label(), c.outcome(), c.evidence())).toList(),
                reading == null ? null : reading.model(), reading == null ? null : reading.readAt(),
                Warning.of(r.extraction() == null ? List.of() : r.extraction().warnings()));
        }).toList());
    }
}
