package com.scrooge.crm.clientrequest.infrastructure.erasure;

import com.scrooge.crm.clientrequest.domain.erasure.ClientErasureRequest;
import com.scrooge.crm.clientrequest.domain.erasure.ClientErasureService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Takes client.erased events from the client-erasure queue and erases each client here. An erasure that fails is left on
 * the queue, delivered again and after five tries dead-lettered, which raises an alarm; running it again is safe.
 *
 * <p>A message that is not a valid client.erased event from Client Management is left too, not deleted: an erasure
 * request must never be dropped silently, and in the dead-letter queue it raises the alarm and stays for someone to read
 * (a changed event contract or a wrong rule). An event for another legal entity's client is deleted with a warning: no
 * case here can be theirs, and it would never succeed. Logs hold ids only.
 */
@Component
class ClientErasureScheduler {

    private static final Logger log = LoggerFactory.getLogger(ClientErasureScheduler.class);

    private final ClientErasureQueueAdapter queue;
    private final ClientErasureService erasure;
    private final String legalEntityId;

    ClientErasureScheduler(ClientErasureQueueAdapter queue, ClientErasureService erasure,
                           @Value("${crm.client-request.audit.legal-entity-id:}") String legalEntityId) {
        this.queue = queue;
        this.erasure = erasure;
        this.legalEntityId = legalEntityId == null ? "" : legalEntityId.strip();
    }

    /** Each poll waits up to 20 s on the queue, so the next starts a moment after the last ends. */
    @Scheduled(fixedDelayString = "${crm.client-request.client-erasure.poll-millis:500}", initialDelay = 10_000)
    void poll() {
        if (!queue.isEnabled()) {
            return;
        }
        try {
            for (ClientErasureQueueAdapter.Received received : queue.receive()) {
                take(received);
            }
        } catch (RuntimeException e) {
            log.warn("the client-erasure queue could not be read: {}", e.getClass().getSimpleName());
        }
    }

    void take(ClientErasureQueueAdapter.Received received) {
        ClientErasureRequest request = received.request();
        if (request == null) {
            log.warn("a message on the client-erasure queue is not a client.erased event ({}); it is left for the dead-letter queue",
                received.problem());
            return;
        }
        if (!legalEntityId.isEmpty() && !legalEntityId.equalsIgnoreCase(request.legalEntityId())) {
            log.warn("client.erased event {} is for legal entity {}, not {}; nothing here is theirs, so it is removed",
                request.eventId(), request.legalEntityId(), legalEntityId);
            queue.done(received);
            return;
        }
        try {
            ClientErasureService.Result result = erasure.erase(request);
            queue.done(received);
            log.info("client {} erased (event {}): {} case(s) kept as tombstones, {} row(s) changed, {} file(s) deleted, "
                    + "{} transcript(s) deleted", request.clientId(), request.eventId(), result.cases(), result.changedRows(),
                result.filesDeleted(), result.transcriptsDeleted());
        } catch (RuntimeException e) {
            log.warn("client {} (event {}) could not be erased now and will be tried again: {}", request.clientId(),
                request.eventId(), e.getClass().getSimpleName());
        }
    }
}
