package com.scrooge.crm.meetingcopilot.domain.audit;

import java.time.Clock;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Records invariant 5's workflow events: generation, regeneration, review,
 * approval and processing failures. A plain synchronous write - see
 * {@link CopilotEvent}'s Javadoc for why this is not an outbox.
 */
@Service
public class CopilotEventService {

    private final Clock clock;
    private final CopilotEventRepository events;

    public CopilotEventService(Clock clock, CopilotEventRepository events) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.events = Objects.requireNonNull(events, "events");
    }

    /**
     * Records one workflow event under a fresh correlation ID.
     *
     * @param actorId nullable - see {@link CopilotEvent#record}
     */
    public void record(UUID actorId, UUID meetingId, UUID clientId, String action, CopilotEventOutcome outcome, String detail) {
        Objects.requireNonNull(meetingId, "meetingId");
        Objects.requireNonNull(clientId, "clientId");
        events.save(CopilotEvent.record(
                UUID.randomUUID(), actorId, meetingId, clientId, action, outcome, detail, clock.instant(),
                CorrelationId.fresh().value()));
    }

    /**
     * Records an event about an Agent's own account rather than a meeting - connecting or disconnecting a
     * source. {@code detail} must never carry a token, a code, a state value or a provider response.
     */
    public void recordAccountEvent(UUID actorId, String action, CopilotEventOutcome outcome, String detail) {
        events.save(CopilotEvent.record(
                UUID.randomUUID(), actorId, null, null, action, outcome, detail, clock.instant(),
                CorrelationId.fresh().value()));
    }
}
