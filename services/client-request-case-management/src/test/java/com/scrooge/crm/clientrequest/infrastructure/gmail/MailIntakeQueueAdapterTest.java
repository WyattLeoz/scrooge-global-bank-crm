package com.scrooge.crm.clientrequest.infrastructure.gmail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.mailbox.MailIntakeService;
import com.scrooge.crm.clientrequest.domain.mailbox.MailIntakeWorker;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxConnectionService;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

class MailIntakeQueueAdapterTest {

    private static final String URL = "https://sqs.ap-southeast-1.amazonaws.com/123456789012/scrooge-crm-dev-case-intake";

    private final SqsClient sqs = mock(SqsClient.class);
    private final MailIntakeWorker worker = mock(MailIntakeWorker.class);
    private final MailIntakeQueueAdapter queue = new MailIntakeQueueAdapter(URL, sqs, worker);

    @Test
    @SuppressWarnings("unchecked")
    void aMessageHoldsTheAgentAndGmailIdOnly() {
        queue.send("agent-1", "m2");

        ArgumentCaptor<Consumer<SendMessageRequest.Builder>> sent = ArgumentCaptor.forClass(Consumer.class);
        verify(sqs).sendMessage(sent.capture());
        SendMessageRequest.Builder sendBuilder = SendMessageRequest.builder();
        sent.getValue().accept(sendBuilder);
        SendMessageRequest request = sendBuilder.build();
        assertThat(request.queueUrl()).isEqualTo(URL);
        assertThat(request.messageBody()).isIn("{\"agentId\":\"agent-1\",\"gmailMessageId\":\"m2\"}",
            "{\"gmailMessageId\":\"m2\",\"agentId\":\"agent-1\"}");
    }

    @Test
    @SuppressWarnings("unchecked")
    void eachPollLongPollsForTwentySecondsAndHidesAnEmailForItsSortingTime() {
        when(sqs.receiveMessage(any(Consumer.class))).thenReturn(ReceiveMessageResponse.builder().messages(
            Message.builder().receiptHandle("h1").body("{\"agentId\":\"agent-1\",\"gmailMessageId\":\"m2\"}").build(),
            Message.builder().receiptHandle("h2").body("not json").build()).build());

        var received = queue.receive();

        ArgumentCaptor<Consumer<ReceiveMessageRequest.Builder>> asked = ArgumentCaptor.forClass(Consumer.class);
        verify(sqs).receiveMessage(asked.capture());
        ReceiveMessageRequest.Builder receiveBuilder = ReceiveMessageRequest.builder();
        asked.getValue().accept(receiveBuilder);
        ReceiveMessageRequest request = receiveBuilder.build();
        assertThat(request.waitTimeSeconds()).isEqualTo(20);
        assertThat(request.visibilityTimeout()).isEqualTo(300);
        assertThat(received).containsExactly(new MailIntakeQueueAdapter.Received("h1", "agent-1", "m2"),
            new MailIntakeQueueAdapter.Received("h2", null, null));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aSortedEmailIsDeletedAndOneThatFailedOrIsNotOursIsLeftForRedelivery() {
        MailIntakeScheduler scheduler = new MailIntakeScheduler(mock(MailboxConnectionService.class), mock(MailIntakeService.class), queue, worker);
        when(worker.process("agent-1", "bad")).thenThrow(new IllegalStateException("throttled"));

        scheduler.take(new MailIntakeQueueAdapter.Received("h1", "agent-1", "m2"));
        scheduler.take(new MailIntakeQueueAdapter.Received("h2", "agent-1", "bad"));
        scheduler.take(new MailIntakeQueueAdapter.Received("h3", null, null));

        ArgumentCaptor<Consumer<DeleteMessageRequest.Builder>> deleted = ArgumentCaptor.forClass(Consumer.class);
        verify(sqs).deleteMessage(deleted.capture());
        DeleteMessageRequest.Builder deleteBuilder = DeleteMessageRequest.builder();
        deleted.getValue().accept(deleteBuilder);
        assertThat(deleteBuilder.build().receiptHandle()).isEqualTo("h1");
    }

    @Test
    void withoutAQueueEachEmailIsSortedOnABackgroundThread() {
        MailIntakeQueueAdapter local = new MailIntakeQueueAdapter("", (SqsClient) null, worker);

        local.send("agent-1", "m2");

        assertThat(local.usesSqs()).isFalse();
        verify(worker, timeout(2000)).process("agent-1", "m2");
        verify(sqs, never()).sendMessage(any(SendMessageRequest.class));
        local.close();
    }
}
