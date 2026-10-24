package com.scrooge.crm.clientrequest.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientrequest.domain.CaseAttachment;
import com.scrooge.crm.clientrequest.domain.CaseAttachmentRepository;
import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.CreateCaseCommand;
import com.scrooge.crm.clientrequest.domain.MailMessage;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.documents.AttachmentReading;
import com.scrooge.crm.clientrequest.domain.documents.AttachmentReadingRepository;
import com.scrooge.crm.clientrequest.domain.documents.DocumentReadingService;
import com.scrooge.crm.clientrequest.domain.documents.ReadingStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The READING status and the stale sweep against the real schema (V7). */
@SpringBootTest
@ActiveProfiles("local")
@Testcontainers(disabledWithoutDocker = true)
class DocumentReadingsIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired CaseService cases;
    @Autowired CaseAttachmentRepository attachments;
    @Autowired AttachmentReadingRepository readings;
    @Autowired DocumentReadingService documents;

    private UUID attachment(UUID caseId, String name) {
        CaseAttachment attachment = new CaseAttachment(caseId, "gm-" + name, new MailMessage.Attachment("att-" + name, name, "application/pdf", 100),
            Instant.now());
        attachment.stored("cases/" + caseId + "/" + name);
        return attachments.saveAndFlush(attachment).id();
    }

    private void reading(UUID attachmentId, ReadingStatus status, Instant at) {
        AttachmentReading reading = new AttachmentReading(attachmentId);
        if (status == ReadingStatus.READING) reading.reading(at); else reading.notRead(status, "earlier", at);
        readings.saveAndFlush(reading);
    }

    @Test
    void onlyReadingsStillWaitingPastTheLimitAreMarkedFailed() {
        UUID caseId = cases.create(new CreateCaseCommand(RequestCategory.PERSONAL_DETAILS_CHANGE, "Tan Wei Ming", "CLI-1", "Moved"), "agent-1")
            .view().requestCase().id();
        Instant now = Instant.now();
        UUID waitingLong = attachment(caseId, "a.pdf");
        UUID waitingBriefly = attachment(caseId, "b.pdf");
        UUID failedLongAgo = attachment(caseId, "c.pdf");
        reading(waitingLong, ReadingStatus.READING, now.minus(Duration.ofHours(1)));
        reading(waitingBriefly, ReadingStatus.READING, now.minus(Duration.ofMinutes(5)));
        reading(failedLongAgo, ReadingStatus.UNSUPPORTED, now.minus(Duration.ofHours(2)));

        assertThat(documents.expireStale()).isEqualTo(1);

        assertThat(readings.findById(waitingLong).orElseThrow().status()).isEqualTo(ReadingStatus.FAILED);
        assertThat(readings.findById(waitingLong).orElseThrow().detail()).contains("try again");
        assertThat(readings.findById(waitingBriefly).orElseThrow().status()).isEqualTo(ReadingStatus.READING);
        assertThat(readings.findById(failedLongAgo).orElseThrow().status()).isEqualTo(ReadingStatus.UNSUPPORTED);
        assertThat(attachments.findById(waitingLong).orElseThrow().storedKey()).isEqualTo("cases/" + caseId + "/a.pdf");
    }
}
