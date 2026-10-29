package com.scrooge.crm.clientrequest.domain.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.CaseAttachment;
import com.scrooge.crm.clientrequest.domain.CaseDetail;
import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.CaseStatus;
import com.scrooge.crm.clientrequest.domain.CaseView;
import com.scrooge.crm.clientrequest.domain.MailMessage;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.context.CaseContext;
import com.scrooge.crm.clientrequest.domain.context.CaseContextService;
import com.scrooge.crm.clientrequest.domain.context.ClientRecords;
import com.scrooge.crm.clientrequest.domain.documents.DocumentChecks.Outcome;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DocumentCheckServiceTest {

    static final Instant NOW = Instant.parse("2026-10-23T02:00:00Z");
    final CaseService cases = mock(CaseService.class);
    final CaseContextService contexts = mock(CaseContextService.class);
    final DocumentCheckService service = new DocumentCheckService(cases, contexts, Clock.fixed(NOW, ZoneOffset.UTC));

    CaseDetail dispute(AttachmentReading reading, CaseAttachment attachment) {
        RequestCase c = RequestCase.open("CASE-2026-5", RequestCategory.TRANSACTION_DISPUTE, "Tan Wei Ming", UUID.randomUUID().toString(),
            "I was charged S$45.90 twice by GrabFood.", UUID.randomUUID(), NOW);
        return new CaseDetail(new CaseView(c, false, EnumSet.noneOf(CaseStatus.class), false), List.of(), List.of(), List.of(), List.of(attachment),
            reading == null ? List.of() : List.of(reading));
    }

    static CaseAttachment attachment() {
        CaseAttachment a = new CaseAttachment(UUID.randomUUID(), "gm-1", new MailMessage.Attachment("att-1", "statement.png", "image/png", 900), NOW);
        org.springframework.test.util.ReflectionTestUtils.setField(a, "id", UUID.randomUUID());
        return a;
    }

    static AttachmentReading statementReading(CaseAttachment a) {
        AttachmentReading r = new AttachmentReading(a.id());
        r.read(new Extraction(DocumentKind.CARD_STATEMENT, List.of("TAN WEI MING"), null, null, null, "Merlion Bank", LocalDate.of(2026, 10, 1),
            LocalDate.of(2026, 10, 31), List.of(new Extraction.Line(LocalDate.of(2026, 10, 12), "GRABFOOD", new BigDecimal("-45.90"))), null, null, null),
            RequirementCode.STATEMENT, List.of(), "test-model", NOW);
        return r;
    }

    static CaseContext records(String first, String last) {
        return new CaseContext(CaseContext.Status.AVAILABLE, null,
            new ClientRecords(new ClientRecords.Profile(null, first, last, null, null, null, null, "ACTIVE", "APPROVED", NOW), List.of(), List.of(), false),
            List.of(), List.of(), List.of());
    }

    @Test
    void aStatementIsCheckedAgainstTheClientsNameAndTheAmountInTheirEmail() {
        CaseAttachment a = attachment();
        CaseDetail detail = dispute(statementReading(a), a);
        when(cases.get("CASE-2026-5", "agent-1")).thenReturn(detail);
        when(contexts.contextFor(detail, "agent-1")).thenReturn(records("Wei Ming", "Tan"));

        var result = service.forCase("CASE-2026-5", "agent-1").getFirst();
        assertThat(result.requirement()).isEqualTo(RequirementCode.STATEMENT);
        assertThat(result.checks()).extracting(DocumentChecks.Check::outcome).containsOnly(Outcome.PASS);
        assertThat(result.checks().get(2).evidence()).contains("GRABFOOD").contains("S$45.90");
    }

    @Test
    void withTheClientsRecordsDownTheNameCannotBeToldButTheRestIsStillChecked() {
        CaseAttachment a = attachment();
        CaseDetail detail = dispute(statementReading(a), a);
        when(cases.get("CASE-2026-5", "agent-1")).thenReturn(detail);
        when(contexts.contextFor(detail, "agent-1")).thenReturn(new CaseContext(CaseContext.Status.UNAVAILABLE, "down", null, List.of(), List.of(), List.of()));

        var checks = service.forCase("CASE-2026-5", "agent-1").getFirst().checks();
        assertThat(checks.get(1).outcome()).isEqualTo(Outcome.UNKNOWN);
        assertThat(checks.get(2).outcome()).isEqualTo(Outcome.PASS);
    }

    @Test
    void withNothingReadClientManagementIsNotAsked() {
        CaseAttachment a = attachment();
        when(cases.get("CASE-2026-5", "agent-1")).thenReturn(dispute(null, a));
        var result = service.forCase("CASE-2026-5", "agent-1").getFirst();
        assertThat(result.reading()).isNull();
        assertThat(result.checks()).isEmpty();
        verify(contexts, never()).contextFor(any(CaseDetail.class), any(String.class));
    }
}
