package com.scrooge.crm.clientrequest.domain.mailbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.AuditTrail;
import com.scrooge.crm.clientrequest.domain.CaseAttachment;
import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.MailMessage;
import com.scrooge.crm.clientrequest.domain.documents.DocumentReadingService;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class CaseMailServiceTest {

    private final CaseService cases = mock(CaseService.class);
    private final MailboxConnectionService connections = mock(MailboxConnectionService.class);
    private final DocumentReadingService documents = mock(DocumentReadingService.class);
    private final AuditTrail audit = mock(AuditTrail.class);
    private final CaseMailService service = new CaseMailService(cases, connections, mock(GmailPort.class), documents, audit);

    private final UUID caseId = UUID.randomUUID();
    private final CaseAttachment bill = new CaseAttachment(caseId, "gm-1",
        new MailMessage.Attachment("att-1", "bill.pdf", "application/pdf", 2000), Instant.EPOCH);

    @Test
    void aDownloadIsAuditedAsTheAgentsWithTheCaseAndNothingFromTheFile() {
        ReflectionTestUtils.setField(bill, "id", UUID.randomUUID());
        when(cases.attachment("CASE-2026-1", "agent-1", bill.id())).thenReturn(bill);
        when(documents.content(eq(bill), any())).thenReturn(new byte[] {1, 2});

        CaseMailService.AttachmentContent content = service.attachment("CASE-2026-1", "agent-1", bill.id());

        assertThat(content.bytes()).containsExactly(1, 2);
        verify(audit).caseAction(AuditTrail.ATTACHMENT_DOWNLOADED, caseId, "agent-1", null, null);
    }

    @Test
    void aReadTheAgentAsksForIsSentAsTheirs() {
        ReflectionTestUtils.setField(bill, "id", UUID.randomUUID());
        when(documents.isEnabled()).thenReturn(true);
        when(cases.attachment("CASE-2026-1", "agent-1", bill.id())).thenReturn(bill);

        service.readAttachment("CASE-2026-1", "agent-1", bill.id());

        verify(documents).read(eq(bill), eq("agent-1"), any());
    }
}
