package com.scrooge.crm.clientrequest.infrastructure.erasure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.erasure.ClientErasureRequest;
import com.scrooge.crm.clientrequest.domain.erasure.ClientErasureService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse;

class ClientErasureQueueAdapterTest {

    private static final String URL = "https://sqs.ap-southeast-1.amazonaws.com/123456789012/scrooge-crm-dev-case-client-erasure";
    private static final UUID EVENT = UUID.fromString("0b9f4c8e-7d43-4a8f-9a36-5f0b3f3b2a11");
    private static final UUID CLIENT = UUID.fromString("6f1d2c3b-4a59-4e6f-8a7b-9c0d1e2f3a4b");

    private final SqsClient sqs = mock(SqsClient.class);
    private final ClientErasureQueueAdapter queue = new ClientErasureQueueAdapter(URL, sqs);
    private final ClientErasureService erasure = mock(ClientErasureService.class);
    private final ClientErasureScheduler scheduler = new ClientErasureScheduler(queue, erasure, "sg");

    /** As the EventBridge rule delivers it: the whole EventBridge event is the SQS body. */
    static String event(String source, String detailType, String clientId, String legalEntityId) {
        return """
            {"version":"0","id":"3c1f0e9a-1111-4b2c-9d3e-000000000001","detail-type":"%s","source":"%s",
             "account":"123456789012","time":"2026-11-03T02:00:00Z","region":"ap-southeast-1","resources":[],
             "detail":{"eventId":"%s","deduplicationKey":"client-erased:%s",
                       "data":{"clientId":"%s","legalEntityId":"%s","erasedAt":"2026-11-03T01:59:58.123Z"}}}"""
            .formatted(detailType, source, EVENT, clientId, clientId, legalEntityId);
    }

    @Test
    void aClientErasedEventFromClientManagementIsRead() {
        var received = ClientErasureQueueAdapter.parse("h1", event("crm.client-management", "client.erased", CLIENT.toString(), "sg"));

        assertThat(received.problem()).isNull();
        assertThat(received.request()).isEqualTo(
            new ClientErasureRequest(EVENT, CLIENT, "sg", Instant.parse("2026-11-03T01:59:58.123Z")));
    }

    @Test
    void anEventFromAnotherSourceOrOfAnotherTypeIsNotAnErasure() {
        assertThat(ClientErasureQueueAdapter.parse("h", event("crm.engagement-outreach", "client.erased", CLIENT.toString(), "sg")))
            .isEqualTo(new ClientErasureQueueAdapter.Received("h", null, "not from Client Management"));
        assertThat(ClientErasureQueueAdapter.parse("h", event("crm.client-management", "client.updated", CLIENT.toString(), "sg")))
            .isEqualTo(new ClientErasureQueueAdapter.Received("h", null, "not a client.erased event"));
    }

    @Test
    void aMalformedMessageIsNotAnErasure() {
        for (String body : List.of("not json", "[]", "null", "",
            event("crm.client-management", "client.erased", "", "sg"),
            event("crm.client-management", "client.erased", "CLI-1", "sg"),
            // UUID.fromString takes this, but no case holds a client id in that form.
            event("crm.client-management", "client.erased", "1-2-3-4-5", "sg"),
            event("crm.client-management", "client.erased", CLIENT.toString(), ""),
            """
            {"source":"crm.client-management","detail-type":"client.erased","detail":{"eventId":"%s","data":{"clientId":"%s",
             "legalEntityId":"sg","erasedAt":"yesterday"}}}""".formatted(EVENT, CLIENT),
            """
            {"source":"crm.client-management","detail-type":"client.erased","detail":{"data":{"clientId":"%s",
             "legalEntityId":"sg","erasedAt":"2026-11-03T01:59:58Z"}}}""".formatted(CLIENT))) {
            var received = ClientErasureQueueAdapter.parse("h", body);
            assertThat(received.request()).as(body).isNull();
            assertThat(received.problem()).as(body).isNotBlank();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void eachPollLongPollsForTwentySecondsAndHidesAMessageForFiveMinutes() {
        when(sqs.receiveMessage(any(Consumer.class))).thenReturn(ReceiveMessageResponse.builder().messages(
            Message.builder().receiptHandle("h1").body(event("crm.client-management", "client.erased", CLIENT.toString(), "sg")).build(),
            Message.builder().receiptHandle("h2").body("not json").build()).build());

        var received = queue.receive();

        ArgumentCaptor<Consumer<ReceiveMessageRequest.Builder>> asked = ArgumentCaptor.forClass(Consumer.class);
        verify(sqs).receiveMessage(asked.capture());
        ReceiveMessageRequest.Builder builder = ReceiveMessageRequest.builder();
        asked.getValue().accept(builder);
        ReceiveMessageRequest request = builder.build();
        assertThat(request.queueUrl()).isEqualTo(URL);
        assertThat(request.waitTimeSeconds()).isEqualTo(20);
        assertThat(request.visibilityTimeout()).isEqualTo(300);
        assertThat(request.maxNumberOfMessages()).isEqualTo(5);
        assertThat(received).extracting(ClientErasureQueueAdapter.Received::handle).containsExactly("h1", "h2");
        assertThat(received.get(0).request().clientId()).isEqualTo(CLIENT);
        assertThat(received.get(1).request()).isNull();
    }

    @Test
    void withoutAQueueUrlNothingIsRead() {
        ClientErasureQueueAdapter off = new ClientErasureQueueAdapter("", (String) null);

        assertThat(off.isEnabled()).isFalse();
        new ClientErasureScheduler(off, erasure, "sg").poll();
        verify(erasure, never()).erase(any());
    }

    @Test
    void anErasedClientIsDeletedFromTheQueueAndOneThatFailedIsLeftForRedelivery() {
        var ok = ClientErasureQueueAdapter.parse("h-ok", event("crm.client-management", "client.erased", CLIENT.toString(), "sg"));
        UUID other = UUID.randomUUID();
        var failing = ClientErasureQueueAdapter.parse("h-fail", event("crm.client-management", "client.erased", other.toString(), "sg"));
        when(erasure.erase(ok.request())).thenReturn(new ClientErasureService.Result(2, 9, 1, 0));
        when(erasure.erase(failing.request())).thenThrow(new IllegalStateException("database unavailable"));

        scheduler.take(ok);
        scheduler.take(failing);

        assertThat(deletedHandles()).containsExactly("h-ok");
    }

    @Test
    void aMessageThatIsNotAnErasureIsLeftForTheDeadLetterQueue() {
        scheduler.take(ClientErasureQueueAdapter.parse("h-bad", "not json"));
        scheduler.take(ClientErasureQueueAdapter.parse("h-other-type",
            event("crm.client-management", "client.updated", CLIENT.toString(), "sg")));

        verify(erasure, never()).erase(any());
        verify(sqs, never()).deleteMessage(any(Consumer.class));
    }

    @Test
    void anEventForAnotherLegalEntityIsRemovedWithoutErasingAnything() {
        scheduler.take(ClientErasureQueueAdapter.parse("h-hk", event("crm.client-management", "client.erased", CLIENT.toString(), "hk")));

        verify(erasure, never()).erase(any());
        assertThat(deletedHandles()).containsExactly("h-hk");
    }

    @SuppressWarnings("unchecked")
    private List<String> deletedHandles() {
        ArgumentCaptor<Consumer<DeleteMessageRequest.Builder>> deleted = ArgumentCaptor.forClass(Consumer.class);
        verify(sqs, org.mockito.Mockito.atLeast(0)).deleteMessage(deleted.capture());
        return deleted.getAllValues().stream().map(consumer -> {
            DeleteMessageRequest.Builder builder = DeleteMessageRequest.builder();
            consumer.accept(builder);
            DeleteMessageRequest request = builder.build();
            assertThat(request.queueUrl()).isEqualTo(URL);
            return request.receiptHandle();
        }).toList();
    }
}
