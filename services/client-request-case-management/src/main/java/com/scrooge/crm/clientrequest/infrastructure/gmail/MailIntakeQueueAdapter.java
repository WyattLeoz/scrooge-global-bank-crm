package com.scrooge.crm.clientrequest.infrastructure.gmail;

import com.scrooge.crm.clientrequest.domain.mailbox.MailIntakeQueuePort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailIntakeWorker;
import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.SqsClientBuilder;
import tools.jackson.databind.json.JsonMapper;

/**
 * The case-intake queue. With {@code intake-queue-url} set (deployed), messages go to SQS and every task takes them
 * with {@link #receive}; credentials come from the default AWS chain (the task role). Without it (local, tests), each
 * message is sorted on one background thread in this process, so Fetch still never waits for the model.
 */
@Component
class MailIntakeQueueAdapter implements MailIntakeQueuePort {

    private static final Logger log = LoggerFactory.getLogger(MailIntakeQueueAdapter.class);

    /** As the queue's own visibility timeout: one email's classification and attachments, with room to spare. */
    static final int VISIBILITY_SECONDS = 300;
    /** SQS's longest wait (long polling): an empty queue costs one request every 20 s per task. */
    static final int WAIT_SECONDS = 20;
    /** Sorted one after another, so five fit well inside the visibility timeout. */
    static final int BATCH = 5;

    record Received(String handle, String agentId, String gmailMessageId) {
    }

    private final String queueUrl;
    private final SqsClient sqs;
    private final MailIntakeWorker worker;
    private final ExecutorService local;
    private final JsonMapper json = JsonMapper.builder().build();

    @Autowired
    MailIntakeQueueAdapter(@Value("${crm.client-request.gmail.intake-queue-url:}") String queueUrl,
                           @Value("${crm.client-request.gmail.intake-queue-region:}") String region,
                           MailIntakeWorker worker) {
        this(queueUrl, queueUrl == null || queueUrl.isBlank() ? null : client(region), worker);
    }

    /** With a client made elsewhere, for tests. */
    MailIntakeQueueAdapter(String queueUrl, SqsClient sqs, MailIntakeWorker worker) {
        this.queueUrl = queueUrl == null ? "" : queueUrl.strip();
        this.sqs = sqs;
        this.worker = worker;
        this.local = sqs == null ? Executors.newSingleThreadExecutor(Thread.ofVirtual().name("mail-intake").factory()) : null;
    }

    private static SqsClient client(String region) {
        SqsClientBuilder builder = SqsClient.builder().httpClient(UrlConnectionHttpClient.create());
        if (region != null && !region.isBlank()) {
            builder.region(Region.of(region.strip()));
        }
        return builder.build();
    }

    boolean usesSqs() {
        return sqs != null;
    }

    @Override
    public void send(String agentId, String gmailMessageId) {
        if (sqs == null) {
            local.execute(() -> {
                try {
                    worker.process(agentId, gmailMessageId);
                } catch (RuntimeException e) {
                    // Locally there is no redelivery; the next sync after REQUEUE_AFTER queues it again.
                    log.warn("gmail message could not be sorted into a case: {}", e.getClass().getSimpleName());
                }
            });
            return;
        }
        String body = json.writeValueAsString(Map.of("agentId", agentId, "gmailMessageId", gmailMessageId));
        sqs.sendMessage(request -> request.queueUrl(queueUrl).messageBody(body));
    }

    /** Waits up to 20 s for messages. One that cannot be parsed is returned with null ids, for the caller to leave. */
    List<Received> receive() {
        return sqs.receiveMessage(request -> request.queueUrl(queueUrl).maxNumberOfMessages(BATCH)
                .waitTimeSeconds(WAIT_SECONDS).visibilityTimeout(VISIBILITY_SECONDS))
            .messages().stream().map(message -> parse(message.receiptHandle(), message.body())).toList();
    }

    void done(Received received) {
        sqs.deleteMessage(request -> request.queueUrl(queueUrl).receiptHandle(received.handle()));
    }

    private Received parse(String handle, String body) {
        try {
            Map<?, ?> fields = json.readValue(body, Map.class);
            if (fields.get("agentId") instanceof String agentId && fields.get("gmailMessageId") instanceof String id) {
                return new Received(handle, agentId, id);
            }
        } catch (RuntimeException e) {
            // Falls through: not an intake message.
        }
        return new Received(handle, null, null);
    }

    @PreDestroy
    void close() {
        if (sqs != null) {
            sqs.close();
        } else {
            local.shutdownNow();
        }
    }
}
