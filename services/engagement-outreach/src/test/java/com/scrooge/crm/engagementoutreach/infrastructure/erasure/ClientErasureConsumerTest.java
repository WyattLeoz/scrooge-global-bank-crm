package com.scrooge.crm.engagementoutreach.infrastructure.erasure;

import static com.scrooge.crm.engagementoutreach.infrastructure.erasure.ClientErasedMessageTest.CLIENT_ID;
import static com.scrooge.crm.engagementoutreach.infrastructure.erasure.ClientErasedMessageTest.body;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.engagementoutreach.domain.erasure.ClientErasure;
import com.scrooge.crm.engagementoutreach.domain.erasure.ClientErasurePort.Erased;
import com.scrooge.crm.engagementoutreach.domain.erasure.ClientErasureService;
import com.scrooge.crm.engagementoutreach.infrastructure.config.ClientErasureProperties;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse;
import software.amazon.awssdk.services.sqs.model.SqsException;

/** The queue side of client erasure: how it polls, and when a message is finished with. */
class ClientErasureConsumerTest {

    private static final String QUEUE = "https://sqs.ap-southeast-1.amazonaws.com/123456789012/client-erasure";

    private final SqsClient sqs = mock(SqsClient.class);
    private final ClientErasureService erasures = mock(ClientErasureService.class);
    private final ClientErasureConsumer consumer = new ClientErasureConsumer(sqs,
            new ClientErasureProperties(" " + QUEUE + " ", 5, 20, Duration.ofSeconds(5)), erasures);

    private static Message message(String body) {
        return Message.builder().messageId("m-1").receiptHandle("receipt-1").body(body).build();
    }

    private void deleted() {
        ArgumentCaptor<DeleteMessageRequest> delete = ArgumentCaptor.forClass(DeleteMessageRequest.class);
        verify(sqs).deleteMessage(delete.capture());
        assertThat(delete.getValue().queueUrl()).isEqualTo(QUEUE);
        assertThat(delete.getValue().receiptHandle()).isEqualTo("receipt-1");
    }

    @Test
    void longPollsASmallBatch() {
        when(sqs.receiveMessage(any(ReceiveMessageRequest.class)))
                .thenReturn(ReceiveMessageResponse.builder().messages(List.of()).build());

        consumer.pollOnce();

        ArgumentCaptor<ReceiveMessageRequest> receive = ArgumentCaptor.forClass(ReceiveMessageRequest.class);
        verify(sqs).receiveMessage(receive.capture());
        assertThat(receive.getValue().queueUrl()).isEqualTo(QUEUE);
        assertThat(receive.getValue().waitTimeSeconds()).isEqualTo(20);
        assertThat(receive.getValue().maxNumberOfMessages()).isEqualTo(5);
    }

    @Test
    void anAppliedErasureIsDeletedFromTheQueue() {
        when(sqs.receiveMessage(any(ReceiveMessageRequest.class)))
                .thenReturn(ReceiveMessageResponse.builder().messages(List.of(message(body("sg")))).build());
        when(erasures.erase(any())).thenReturn(new ClientErasureService.Outcome(true, new Erased(2, 1, 0)));

        consumer.pollOnce();

        ArgumentCaptor<ClientErasure> erased = ArgumentCaptor.forClass(ClientErasure.class);
        verify(erasures).erase(erased.capture());
        assertThat(erased.getValue().clientId()).isEqualTo(UUID.fromString(CLIENT_ID));
        deleted();
    }

    @Test
    void anErasureForAnotherLegalEntityIsDropped() {
        when(erasures.erase(any())).thenReturn(new ClientErasureService.Outcome(false, Erased.NOTHING));

        consumer.handle(message(body("my")));

        deleted();
    }

    @Test
    void anUnreadableMessageIsLeftForTheDeadLetterQueue() {
        consumer.handle(message("{\"source\":\"crm.client-management\",\"detail-type\":\"client.updated\"}"));

        verifyNoInteractions(erasures);
        verify(sqs, never()).deleteMessage(any(DeleteMessageRequest.class));
    }

    @Test
    void aFailedErasureIsLeftForRedelivery() {
        when(erasures.erase(any())).thenThrow(new IllegalStateException("database unavailable"));

        consumer.handle(message(body("sg")));

        verify(sqs, never()).deleteMessage(any(DeleteMessageRequest.class));
    }

    @Test
    void aFailedDeleteIsHarmless() {
        when(erasures.erase(any())).thenReturn(new ClientErasureService.Outcome(true, Erased.NOTHING));
        when(sqs.deleteMessage(any(DeleteMessageRequest.class)))
                .thenThrow(SqsException.builder().message("throttled").build());

        consumer.handle(message(body("sg")));

        deleted();
    }
}
