package com.scrooge.crm.clientrequest.infrastructure.documents;

import com.scrooge.crm.clientrequest.domain.documents.DocumentPipelinePort;
import com.scrooge.crm.clientrequest.domain.documents.DocumentReadingService;
import com.scrooge.crm.clientrequest.domain.documents.ReaderResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Applies what the document reader read, every few seconds, on every task: the queue hands each result to one of
 * them. A result that cannot be parsed or applied is left on the queue, delivered again and then dead-lettered, where
 * it can be looked at. Separately, readings that never got a result are marked failed, so they can be read again.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "crm.client-request.documents.provider", havingValue = "reader")
class ReadingsPoller {

    private static final Logger log = LoggerFactory.getLogger(ReadingsPoller.class);

    private final DocumentPipelinePort pipeline;
    private final DocumentReadingService documents;

    ReadingsPoller(DocumentPipelinePort pipeline, DocumentReadingService documents) {
        this.pipeline = pipeline;
        this.documents = documents;
    }

    /** Each poll waits up to 20 s on the queue (long polling), so the next starts a moment after the last ends. */
    @Scheduled(fixedDelayString = "${crm.client-request.documents.poll-millis:500}", initialDelay = 10_000)
    void poll() {
        try {
            for (DocumentPipelinePort.Result result : pipeline.results()) {
                apply(result);
            }
        } catch (RuntimeException e) {
            log.warn("document readings could not be fetched: {}", e.getClass().getSimpleName());
        }
    }

    /** On its own schedule, so it still runs when the queue cannot be read. */
    @Scheduled(fixedDelay = 60_000, initialDelay = 30_000)
    void expireStale() {
        try {
            int expired = documents.expireStale();
            if (expired > 0) {
                log.warn("{} document reading(s) got no result in time and were marked failed", expired);
            }
        } catch (RuntimeException e) {
            log.warn("waiting document readings could not be checked: {}", e.getClass().getSimpleName());
        }
    }

    void apply(DocumentPipelinePort.Result result) {
        try {
            documents.apply(ReaderResult.parse(result.body()));
            pipeline.done(result);
        } catch (IllegalArgumentException e) {
            log.warn("a message on the readings queue was not a reader result; it is left for the dead-letter queue");
        } catch (RuntimeException e) {
            log.warn("a document reading could not be applied and will be tried again: {}", e.getClass().getSimpleName());
        }
    }
}
