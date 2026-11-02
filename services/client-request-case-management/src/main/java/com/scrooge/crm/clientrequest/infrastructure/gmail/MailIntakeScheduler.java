package com.scrooge.crm.clientrequest.infrastructure.gmail;

import com.scrooge.crm.clientrequest.domain.mailbox.MailIntakeService;
import com.scrooge.crm.clientrequest.domain.mailbox.MailIntakeWorker;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxConnectionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Background Gmail intake on every task: the 5-minute sync of every connected agent (one task at a time; the others
 * find the lock taken and skip), and, when the case-intake queue is SQS, taking emails from it to sort. An email whose
 * sorting fails is left on the queue, delivered again and after five tries dead-lettered, which raises an alarm.
 */
@Component
class MailIntakeScheduler {

    private static final Logger log = LoggerFactory.getLogger(MailIntakeScheduler.class);

    private final MailboxConnectionService connections;
    private final MailIntakeService intake;
    private final MailIntakeQueueAdapter queue;
    private final MailIntakeWorker worker;

    MailIntakeScheduler(MailboxConnectionService connections, MailIntakeService intake, MailIntakeQueueAdapter queue, MailIntakeWorker worker) {
        this.connections = connections;
        this.intake = intake;
        this.queue = queue;
        this.worker = worker;
    }

    @Scheduled(fixedDelayString = "${crm.client-request.gmail.sync-interval:5m}", initialDelayString = "1m")
    void syncAll() {
        if (!connections.isConfigured()) {
            return;
        }
        try {
            int queued = intake.syncAll();
            if (queued > 0) {
                log.info("gmail sync queued {} new email(s) for intake", queued);
            }
        } catch (RuntimeException e) {
            log.warn("gmail sync could not run: {}", e.getClass().getSimpleName());
        }
    }

    /** Each poll waits up to 20 s on the queue, so the next starts a moment after the last ends. */
    @Scheduled(fixedDelayString = "${crm.client-request.gmail.intake-poll-millis:500}", initialDelay = 10_000)
    void poll() {
        if (!queue.usesSqs()) {
            return;
        }
        try {
            for (MailIntakeQueueAdapter.Received received : queue.receive()) {
                take(received);
            }
        } catch (RuntimeException e) {
            log.warn("the case-intake queue could not be read: {}", e.getClass().getSimpleName());
        }
    }

    void take(MailIntakeQueueAdapter.Received received) {
        if (received.agentId() == null) {
            log.warn("a message on the case-intake queue was not an intake message; it is left for the dead-letter queue");
            return;
        }
        try {
            worker.process(received.agentId(), received.gmailMessageId());
            queue.done(received);
        } catch (RuntimeException e) {
            log.warn("a gmail message could not be sorted and will be tried again: {}", e.getClass().getSimpleName());
        }
    }
}
