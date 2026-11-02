package com.scrooge.crm.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutbox;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.FailedSignInAuditService;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.infrastructure.signin.SignInEventPoller;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestConstructor;
import org.testcontainers.junit.jupiter.Testcontainers;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse;

/**
 * A queued failed sign-in becomes exactly one {@code LOGIN_FAILED} record in the real outbox,
 * however often SQS delivers it.
 *
 * <p>The queue is a Mockito {@link SqsClient}: no SQS endpoint or LocalStack is involved, so
 * nothing here proves the deployed queue, IAM or the Lambda in front of it.
 */
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@Import(AuditDispatchTestConfiguration.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
class FailedSignInAuditIT {

    private static final String QUEUE = "https://sqs.ap-southeast-1.amazonaws.com/123456789012/sign-in-events";

    private final FailedSignInAuditService failedSignIns;
    private final CrmUserRepository users;
    private final AuditOutboxRepository outbox;

    FailedSignInAuditIT(FailedSignInAuditService failedSignIns, CrmUserRepository users, AuditOutboxRepository outbox) {
        this.failedSignIns = failedSignIns;
        this.users = users;
        this.outbox = outbox;
    }

    private CrmUser user() {
        UUID id = UUID.randomUUID();
        return users.save(CrmUser.invite(id, "Ada", "Lovelace", "ada-" + id + "@example.test", Role.AGENT,
                AuditDispatchTestConfiguration.START));
    }

    private static Message message(String eventId, String userName, String challenge) {
        return Message.builder().messageId("m-" + eventId).receiptHandle("r-" + eventId).body("""
                {"eventId":"%s","userName":"%s","creationDate":"2026-11-02T01:23:45.678Z","eventResponse":"Fail",
                 "challenges":[{"challengeName":"%s","challengeResponse":"Failure"}],"riskDecision":"PASS"}
                """.formatted(eventId, userName, challenge)).build();
    }

    private List<AuditOutbox> failures(CrmUser user) {
        return outbox.findAll().stream()
                .filter(event -> event.action() == AuditAction.LOGIN_FAILED)
                .filter(event -> user.id().equals(event.targetUserId()))
                .toList();
    }

    @Test
    void aRedeliveredMessageIsRecordedOnceAndEveryDeliveryIsAcknowledged() {
        CrmUser user = user();
        String eventId = UUID.randomUUID().toString();
        Message delivery = message(eventId, user.id().toString(), "Password");
        SqsClient sqs = mock(SqsClient.class);
        when(sqs.receiveMessage(any(ReceiveMessageRequest.class)))
                .thenReturn(ReceiveMessageResponse.builder().messages(delivery).build());
        SignInEventPoller poller = new SignInEventPoller(sqs, QUEUE, failedSignIns);

        poller.poll();
        poller.poll();

        assertThat(failures(user)).singleElement().satisfies(event -> {
            assertThat(event.idempotencyKey()).isEqualTo("login-failed:" + eventId);
            assertThat(event.outcome()).isEqualTo(AuditOutcome.FAILED);
            assertThat(event.reasonCode()).isEqualTo("PASSWORD_INCORRECT");
            assertThat(event.occurredAt()).isEqualTo(Instant.parse("2026-11-02T01:23:45.678Z"));
            assertThat(event.actorUserId()).isEqualTo(user.id());
        });
        verify(sqs, times(2)).deleteMessage(any(DeleteMessageRequest.class));
    }

    @Test
    void aWrongTotpCodeIsRecordedAsSuch() {
        CrmUser user = user();

        SqsClient sqs = mock(SqsClient.class);
        when(sqs.receiveMessage(any(ReceiveMessageRequest.class))).thenReturn(ReceiveMessageResponse.builder()
                .messages(message(UUID.randomUUID().toString(), user.id().toString(), "Mfa")).build());
        new SignInEventPoller(sqs, QUEUE, failedSignIns).poll();

        assertThat(failures(user)).singleElement().extracting(AuditOutbox::reasonCode).isEqualTo("MFA_CODE_INCORRECT");
    }

    @Test
    void anAttemptOnAnUnknownAccountIsAcknowledgedWithoutARecord() {
        long before = outbox.count();
        SqsClient sqs = mock(SqsClient.class);
        when(sqs.receiveMessage(any(ReceiveMessageRequest.class))).thenReturn(ReceiveMessageResponse.builder()
                .messages(message(UUID.randomUUID().toString(), UUID.randomUUID().toString(), "Password")).build());

        new SignInEventPoller(sqs, QUEUE, failedSignIns).poll();

        assertThat(outbox.count()).isEqualTo(before);
        verify(sqs).deleteMessage(any(DeleteMessageRequest.class));
    }
}
