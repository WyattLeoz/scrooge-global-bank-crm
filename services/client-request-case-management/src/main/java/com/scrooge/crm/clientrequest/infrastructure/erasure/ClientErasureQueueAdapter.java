package com.scrooge.crm.clientrequest.infrastructure.erasure;

import com.scrooge.crm.clientrequest.domain.erasure.ClientErasureRequest;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.SqsClientBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The client-erasure SQS queue: an EventBridge rule delivers Client Management's {@code client.erased} events to it, as
 * the raw EventBridge event. With {@code queue-url} set (deployed) every task takes them; credentials come from the
 * default AWS chain (the task role). Without it (local, tests) nothing is read.
 */
@Component
class ClientErasureQueueAdapter {

    static final String SOURCE = "crm.client-management";
    static final String DETAIL_TYPE = "client.erased";
    /** As the queue's own visibility timeout: a few clients' database work and file deletes, with room to spare. */
    static final int VISIBILITY_SECONDS = 300;
    /** SQS's longest wait (long polling): an empty queue costs one request every 20 s per task. */
    static final int WAIT_SECONDS = 20;
    static final int BATCH = 5;

    /**
     * One message: a valid event, or {@code request} null and {@code problem} saying, in fixed words, why it is not one.
     * Never holds the message body.
     */
    record Received(String handle, ClientErasureRequest request, String problem) {
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final String queueUrl;
    private final SqsClient sqs;

    @Autowired
    ClientErasureQueueAdapter(@Value("${crm.client-request.client-erasure.queue-url:}") String queueUrl,
                              @Value("${crm.client-request.client-erasure.queue-region:}") String region) {
        this(queueUrl, queueUrl == null || queueUrl.isBlank() ? null : client(region));
    }

    /** With a client made elsewhere, for tests. */
    ClientErasureQueueAdapter(String queueUrl, SqsClient sqs) {
        this.queueUrl = queueUrl == null ? "" : queueUrl.strip();
        this.sqs = sqs;
    }

    private static SqsClient client(String region) {
        SqsClientBuilder builder = SqsClient.builder().httpClient(UrlConnectionHttpClient.create());
        if (region != null && !region.isBlank()) {
            builder.region(Region.of(region.strip()));
        }
        return builder.build();
    }

    boolean isEnabled() {
        return sqs != null;
    }

    /** Waits up to 20 s for messages. */
    List<Received> receive() {
        return sqs.receiveMessage(request -> request.queueUrl(queueUrl).maxNumberOfMessages(BATCH)
                .waitTimeSeconds(WAIT_SECONDS).visibilityTimeout(VISIBILITY_SECONDS))
            .messages().stream().map(message -> parse(message.receiptHandle(), message.body())).toList();
    }

    void done(Received received) {
        sqs.deleteMessage(request -> request.queueUrl(queueUrl).receiptHandle(received.handle()));
    }

    /**
     * Reads an EventBridge event as SQS carries it:
     * {@code {"source":"crm.client-management","detail-type":"client.erased","detail":{"eventId":…,"data":{"clientId":…,
     * "legalEntityId":…,"erasedAt":…}}}}.
     */
    static Received parse(String handle, String body) {
        JsonNode event;
        try {
            event = JSON.readTree(body);
        } catch (RuntimeException e) {
            return invalid(handle, "not JSON");
        }
        if (event == null || !event.isObject()) {
            return invalid(handle, "not an EventBridge event");
        }
        if (!SOURCE.equals(text(event, "source"))) {
            return invalid(handle, "not from Client Management");
        }
        if (!DETAIL_TYPE.equals(text(event, "detail-type"))) {
            return invalid(handle, "not a client.erased event");
        }
        JsonNode detail = event.path("detail");
        JsonNode data = detail.path("data");
        UUID eventId = uuid(text(detail, "eventId"));
        UUID clientId = uuid(text(data, "clientId"));
        String legalEntityId = text(data, "legalEntityId");
        Instant erasedAt = instant(text(data, "erasedAt"));
        if (eventId == null || clientId == null || legalEntityId == null || legalEntityId.isBlank() || erasedAt == null) {
            return invalid(handle, "missing or malformed eventId, clientId, legalEntityId or erasedAt");
        }
        return new Received(handle, new ClientErasureRequest(eventId, clientId, legalEntityId.strip(), erasedAt), null);
    }

    private static Received invalid(String handle, String problem) {
        return new Received(handle, null, problem);
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }

    /** Only the canonical 36-character form, which is how cases hold a client's id; UUID.fromString takes others too. */
    private static UUID uuid(String value) {
        try {
            UUID parsed = value == null ? null : UUID.fromString(value);
            return parsed != null && parsed.toString().equals(value.toLowerCase(java.util.Locale.ROOT)) ? parsed : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Instant instant(String value) {
        try {
            return value == null ? null : Instant.parse(value);
        } catch (RuntimeException e) {
            return null;
        }
    }

    @PreDestroy
    void close() {
        if (sqs != null) {
            sqs.close();
        }
    }
}
