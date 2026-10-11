package com.scrooge.crm.meetingcopilot.support;

import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import com.scrooge.crm.meetingcopilot.domain.external.ExternalContextPort;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * A FAKE calendar connector: whatever a test seeds for a client, nothing from
 * Google. It lets a full-context test exercise the tool loop with an external
 * source present; the real Google behaviour (including client filtering) is
 * covered by {@code GoogleCalendarExternalContextAdapterTest} against a mocked
 * HTTP boundary. Test sources only.
 */
@Component
public class FakeCalendar implements ExternalContextPort {

    private final Map<UUID, List<ContextCandidate>> eventsByClient = new ConcurrentHashMap<>();

    public FakeCalendar seed(UUID clientId, List<ContextCandidate> events) {
        eventsByClient.put(clientId, List.copyOf(events));
        return this;
    }

    @Override
    public List<ContextCandidate> gather(UUID agentId, UUID clientId, String clientEmail, Instant meetingStart) {
        return eventsByClient.getOrDefault(clientId, List.of());
    }

    @Override
    public String toolName() {
        return "search_calendar";
    }

    @Override
    public boolean isAvailable(UUID agentId) {
        return true;
    }
}
