package com.scrooge.crm.clientrequest.infrastructure.notetaker;

import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes notetaker transcripts that are due, so none stays in the notetaker past 48 hours after its meeting. Deleting is
 * idempotent, so more than one task running it does no harm.
 */
@Component
@ConditionalOnProperty(name = "crm.client-request.notetaker.provider", havingValue = "vexa")
class NotetakerSweep {

    private static final Logger log = LoggerFactory.getLogger(NotetakerSweep.class);

    private final NotetakerService notetakers;

    NotetakerSweep(NotetakerService notetakers) {
        this.notetakers = notetakers;
    }

    @Scheduled(fixedDelayString = "${crm.client-request.notetaker.sweep-interval:10m}", initialDelayString = "1m")
    void purge() {
        int purged = notetakers.purgeDue();
        if (purged > 0) {
            log.info("Deleted {} notetaker transcripts", purged);
        }
    }
}
