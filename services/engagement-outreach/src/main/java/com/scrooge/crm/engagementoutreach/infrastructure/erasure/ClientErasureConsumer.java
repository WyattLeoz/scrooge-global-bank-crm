package com.scrooge.crm.engagementoutreach.infrastructure.erasure;

import com.scrooge.crm.engagementoutreach.domain.erasure.ClientErasure;
import com.scrooge.crm.engagementoutreach.domain.erasure.ClientErasurePort.Erased;
import com.scrooge.crm.engagementoutreach.domain.erasure.ClientErasureService;
import com.scrooge.crm.engagementoutreach.infrastructure.config.ClientErasureProperties;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;

/**
 * Long-polls the erasure queue on its own thread, so a 20-second wait never holds up the
 * scheduler the outbox dispatcher runs on. Every replica may run it: SQS gives a message to one
 * receiver at a time, and erasing twice changes nothing.
 *
 * <p>A message is deleted once the erasure is committed, or when it is for a legal entity this
 * deployment does not serve. One that cannot be read is left for SQS to redeliver and then move to
 * the dead-letter queue; one whose erasure fails, for example while the database is unavailable,
 * is retried after the queue's visibility timeout. Logs carry ids and counts only.
 */
final class ClientErasureConsumer implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(ClientErasureConsumer.class);

    private final SqsClient sqs;
    private final String queueUrl;
    private final ClientErasureProperties properties;
    private final ClientErasureService erasures;
    private volatile boolean running;
    private Thread worker;

    ClientErasureConsumer(SqsClient sqs, ClientErasureProperties properties, ClientErasureService erasures) {
        this.sqs = sqs;
        this.queueUrl = properties.queueUrl().trim();
        this.properties = properties;
        this.erasures = erasures;
    }

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        running = true;
        worker = Thread.ofPlatform().name("client-erasure-consumer").daemon(true).start(this::run);
    }

    /**
     * Does not wait for a long poll to return. A message being erased when the replica stops is
     * redelivered, and erasing again changes nothing.
     */
    @Override
    public synchronized void stop() {
        running = false;
        if (worker != null) {
            worker.interrupt();
            worker = null;
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void run() {
        while (running) {
            try {
                pollOnce();
            } catch (RuntimeException unavailable) {
                if (!running) {
                    return;
                }
                LOG.warn("Client erasure queue unavailable: {}", unavailable.getClass().getSimpleName());
                pause();
            }
        }
    }

    /** One long poll, and each message received handled. */
    void pollOnce() {
        List<Message> messages = sqs.receiveMessage(ReceiveMessageRequest.builder()
                .queueUrl(queueUrl)
                .maxNumberOfMessages(properties.batchSize())
                .waitTimeSeconds(properties.waitSeconds())
                .build()).messages();
        messages.forEach(this::handle);
    }

    void handle(Message message) {
        Optional<ClientErasure> parsed = ClientErasedMessage.parse(message.body());
        if (parsed.isEmpty()) {
            LOG.error("Unreadable client erasure messageId={}; left for the dead-letter queue", message.messageId());
            return;
        }
        ClientErasure erasure = parsed.get();
        ClientErasureService.Outcome outcome;
        try {
            outcome = erasures.erase(erasure);
        } catch (RuntimeException failure) {
            // Class name only: a database exception message can quote bound values.
            LOG.warn("Client erasure eventId={} clientId={} not applied yet: {}", erasure.eventId(),
                    erasure.clientId(), failure.getClass().getSimpleName());
            return;
        }
        if (outcome.applied()) {
            Erased erased = outcome.erased();
            LOG.info("Client erasure eventId={} clientId={} applied: attemptNotes={} storedResponses={} "
                    + "closureReasons={}", erasure.eventId(), erasure.clientId(), erased.attemptNotes(),
                    erased.storedResponses(), erased.closureReasons());
        } else {
            LOG.warn("Client erasure eventId={} clientId={} is for legal entity {}, not served here; dropped",
                    erasure.eventId(), erasure.clientId(), erasure.legalEntityId());
        }
        try {
            sqs.deleteMessage(DeleteMessageRequest.builder()
                    .queueUrl(queueUrl).receiptHandle(message.receiptHandle()).build());
        } catch (RuntimeException unavailable) {
            // Redelivered later, and erasing again changes nothing.
            LOG.warn("Could not delete client erasure eventId={}: {}", erasure.eventId(),
                    unavailable.getClass().getSimpleName());
        }
    }

    private void pause() {
        try {
            Thread.sleep(properties.retryDelay());
        } catch (InterruptedException stopping) {
            Thread.currentThread().interrupt();
            running = false;
        }
    }
}
