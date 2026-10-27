package com.scrooge.crm.clientrequest.infrastructure.audit;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "crm.client-request.audit.enabled", havingValue = "true")
public class CaseAuditScheduler {

    private final CaseAuditDispatchService dispatch;
    private final CaseAuditPublisher publisher;

    public CaseAuditScheduler(CaseAuditDispatchService dispatch, CaseAuditPublisher publisher) {
        this.dispatch = dispatch;
        this.publisher = publisher;
    }

    @Scheduled(fixedDelayString = "${crm.client-request.audit.poll-interval:5s}")
    public void dispatch() {
        for (var event : dispatch.pending()) {
            try {
                if (publisher.publish(event)) {
                    dispatch.delivered(event.eventId());
                } else {
                    dispatch.retry(event.eventId());
                }
            } catch (RuntimeException failure) {
                dispatch.retry(event.eventId(), failure);
            }
        }
    }
}
