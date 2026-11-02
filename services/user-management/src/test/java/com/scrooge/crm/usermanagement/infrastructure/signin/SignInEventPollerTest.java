package com.scrooge.crm.usermanagement.infrastructure.signin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.audit.FailedSignIn;
import com.scrooge.crm.usermanagement.domain.audit.FailedSignInAuditService;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse;
import software.amazon.awssdk.services.sqs.model.SqsException;

/** The queue side of failed sign-ins: what is read, and when a message is finished with. */
class SignInEventPollerTest {

    private static final String QUEUE = "https://sqs.ap-southeast-1.amazonaws.com/123456789012/sign-in-events";
    private static final String BODY = """
            {"eventId":"a1b2c3d4-5678-90ab-cdef-EXAMPLE11111","userName":"6f1c1f9e-0d7f-4c55-8a51-0f2b8f1f3c11",
             "creationDate":"2026-11-02T01:23:45.000Z","eventResponse":"Fail",
             "challenges":[{"challengeName":"Password","challengeResponse":"Failure"}],"riskDecision":"PASS"}
            """;

    private final SqsClient sqs = mock(SqsClient.class);
    private final FailedSignInAuditService service = mock(FailedSignInAuditService.class);
    private final SignInEventPoller poller = new SignInEventPoller(sqs, " " + QUEUE + " ", service);

    private static Message message(String body) {
        return Message.builder().messageId("m-1").receiptHandle("receipt-1").body(body).build();
    }

    private void receives(List<Message> messages) {
        when(sqs.receiveMessage(any(ReceiveMessageRequest.class)))
                .thenReturn(ReceiveMessageResponse.builder().messages(messages).build());
    }

    @Test
    void readsTheMessageContract() {
        FailedSignIn signIn = poller.parse(BODY).orElseThrow();

        assertThat(signIn.eventId()).isEqualTo("a1b2c3d4-5678-90ab-cdef-EXAMPLE11111");
        assertThat(signIn.userName()).isEqualTo("6f1c1f9e-0d7f-4c55-8a51-0f2b8f1f3c11");
        assertThat(signIn.occurredAt()).isEqualTo(Instant.parse("2026-11-02T01:23:45Z"));
        assertThat(signIn.challenges()).containsExactly(new FailedSignIn.Challenge("Password", "Failure"));
        assertThat(signIn.riskDecision()).isEqualTo("PASS");
    }

    @Test
    void refusesWhatIsNotAFailedSignIn() {
        assertThat(poller.parse("not json")).isEmpty();
        assertThat(poller.parse("[]")).isEmpty();
        assertThat(poller.parse(BODY.replace("\"Fail\"", "\"Pass\""))).isEmpty();
        assertThat(poller.parse(BODY.replace("2026-11-02T01:23:45.000Z", "yesterday"))).isEmpty();
        assertThat(poller.parse(BODY.replace("\"eventId\":\"a1b2c3d4-5678-90ab-cdef-EXAMPLE11111\",", ""))).isEmpty();
    }

    @Test
    void aRecordedSignInIsDeletedFromTheQueue() {
        receives(List.of(message(BODY)));
        when(service.record(any())).thenReturn(FailedSignInAuditService.Result.RECORDED);

        poller.poll();

        ArgumentCaptor<ReceiveMessageRequest> receive = ArgumentCaptor.forClass(ReceiveMessageRequest.class);
        verify(sqs).receiveMessage(receive.capture());
        assertThat(receive.getValue().queueUrl()).isEqualTo(QUEUE);
        assertThat(receive.getValue().waitTimeSeconds()).isZero();
        ArgumentCaptor<DeleteMessageRequest> delete = ArgumentCaptor.forClass(DeleteMessageRequest.class);
        verify(sqs).deleteMessage(delete.capture());
        assertThat(delete.getValue().receiptHandle()).isEqualTo("receipt-1");
        assertThat(delete.getValue().queueUrl()).isEqualTo(QUEUE);
    }

    @Test
    void anUnknownUserIsAcknowledgedAndDropped() {
        receives(List.of(message(BODY)));
        when(service.record(any())).thenReturn(FailedSignInAuditService.Result.UNKNOWN_USER);

        poller.poll();

        verify(sqs).deleteMessage(any(DeleteMessageRequest.class));
    }

    @Test
    void anUnreadableMessageIsLeftForTheDeadLetterQueue() {
        receives(List.of(message("{\"eventResponse\":\"Fail\"}")));

        poller.poll();

        verifyNoInteractions(service);
        verify(sqs, never()).deleteMessage(any(DeleteMessageRequest.class));
    }

    @Test
    void aFailureToRecordLeavesTheMessageForRedelivery() {
        receives(List.of(message(BODY)));
        when(service.record(any())).thenThrow(new IllegalStateException("database unavailable"));

        poller.poll();

        verify(sqs, never()).deleteMessage(any(DeleteMessageRequest.class));
    }

    @Test
    void anUnreachableQueueEndsTheRunQuietly() {
        when(sqs.receiveMessage(any(ReceiveMessageRequest.class))).thenThrow(SqsException.builder().build());

        poller.poll();

        verifyNoInteractions(service);
    }

    @Test
    void drainsWhileReceivesComeBackFull() {
        List<Message> full = IntStream.range(0, SignInEventPoller.MAX_MESSAGES).mapToObj(i -> message(BODY)).toList();
        when(sqs.receiveMessage(any(ReceiveMessageRequest.class))).thenReturn(
                ReceiveMessageResponse.builder().messages(full).build(),
                ReceiveMessageResponse.builder().messages(Collections.emptyList()).build());
        when(service.record(any())).thenReturn(FailedSignInAuditService.Result.RECORDED);

        poller.poll();

        verify(sqs, times(2)).receiveMessage(any(ReceiveMessageRequest.class));
        verify(service, times(SignInEventPoller.MAX_MESSAGES)).record(any());
    }
}
