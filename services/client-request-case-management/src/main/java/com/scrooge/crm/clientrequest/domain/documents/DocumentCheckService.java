package com.scrooge.crm.clientrequest.domain.documents;

import com.scrooge.crm.clientrequest.domain.CaseAttachment;
import com.scrooge.crm.clientrequest.domain.CaseDetail;
import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.context.CaseContext;
import com.scrooge.crm.clientrequest.domain.context.CaseContextService;
import com.scrooge.crm.clientrequest.domain.context.TransactionInsights;
import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * The checks for every document read on a case, worked out now from what was read and the case's facts: the
 * client's name from Client Management (read live with the agent's token) and the amounts in their email.
 */
@Service
public class DocumentCheckService {

    static final ZoneId SINGAPORE = ZoneId.of("Asia/Singapore");

    private final CaseService cases;
    private final CaseContextService contexts;
    private final Clock clock;

    public DocumentCheckService(CaseService cases, CaseContextService contexts, Clock clock) {
        this.cases = cases;
        this.contexts = contexts;
        this.clock = clock;
    }

    /**
     * @param requirement the checklist item it is evidence for, or null when none
     * @param checks      empty when the document was not read, or no checklist item takes it
     */
    public record DocumentResult(CaseAttachment attachment, AttachmentReading reading, Extraction extraction, RequirementCode requirement,
                                 List<DocumentChecks.Check> checks) {
    }

    public List<DocumentResult> forCase(String caseNumber, String agentId) {
        CaseDetail detail = cases.get(caseNumber, agentId);
        Map<java.util.UUID, AttachmentReading> readings = detail.readings().stream()
            .collect(Collectors.toMap(AttachmentReading::attachmentId, Function.identity()));
        if (readings.values().stream().allMatch(r -> r.extraction().isEmpty())) {
            return detail.attachments().stream().map(a -> new DocumentResult(a, readings.get(a.id()), null, null, List.of())).toList();
        }
        CaseContext context = contexts.contextFor(detail, agentId);
        String clientName = context.records() == null || context.records().profile() == null ? null
            : String.join(" ", nonBlank(context.records().profile().firstName()), nonBlank(context.records().profile().lastName())).strip();
        StringBuilder written = new StringBuilder(detail.view().requestCase().details());
        detail.messages().stream().filter(m -> m.direction() == com.scrooge.crm.clientrequest.domain.CaseMessage.Direction.INBOUND)
            .forEach(m -> written.append('\n').append(m.bodyText()));
        var facts = new DocumentChecks.Facts(clientName == null || clientName.isBlank() ? null : clientName,
            TransactionInsights.amountsMentioned(written.toString()), clock.instant().atZone(SINGAPORE).toLocalDate());
        return detail.attachments().stream().map(attachment -> {
            AttachmentReading reading = readings.get(attachment.id());
            Extraction extraction = reading == null ? null : reading.extraction().orElse(null);
            if (extraction == null) {
                return new DocumentResult(attachment, reading, null, null, List.of());
            }
            RequirementCode requirement = DocumentChecks.requirementFor(extraction.kind(), detail.view().requestCase().category()).orElse(null);
            return new DocumentResult(attachment, reading, extraction, requirement,
                requirement == null ? List.of() : DocumentChecks.check(requirement, extraction, facts));
        }).toList();
    }

    private static String nonBlank(String value) {
        return value == null ? "" : value.strip();
    }
}
