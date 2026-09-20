package com.scrooge.crm.meetingcopilot.infrastructure.mcp;

import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import com.scrooge.crm.meetingcopilot.domain.external.ExternalContextPort;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Stub Gmail {@link ExternalContextPort}. Real Gmail integration stays
 * simulated even after Phase 9's Google Calendar adapter goes live - the
 * source spec permits "at least two working or simulated external sources",
 * and Google's {@code gmail.readonly} scope is restricted and needs app
 * verification for anyone but the developer, unlike Calendar's
 * non-restricted {@code calendar.readonly} (Phase 9 decided scope).
 *
 * <p>{@link #seed} lets a test or the demo replace the default with
 * specific fixtures for one client. Unseeded, {@link #gather} still returns
 * two realistic fixture threads (dated relative to {@code meetingStart})
 * rather than nothing, so a freshly-started app or an unseeded demo meeting
 * has something plausible for "Gmail" to show without any setup step.
 */
@Component
public class GmailStubExternalContextAdapter implements ExternalContextPort {

    private final Map<UUID, List<ContextCandidate>> byClient = new ConcurrentHashMap<>();

    @Override
    public List<ContextCandidate> gather(UUID clientId, Instant meetingStart) {
        List<ContextCandidate> seeded = byClient.get(clientId);
        return seeded != null ? seeded : defaultFixtures(meetingStart);
    }

    public void seed(UUID clientId, List<ContextCandidate> candidates) {
        byClient.put(clientId, List.copyOf(candidates));
    }

    private static List<ContextCandidate> defaultFixtures(Instant meetingStart) {
        return List.of(
                new ContextCandidate(SourceKind.GMAIL_THREAD, "gmail-thread-1", meetingStart.minus(Duration.ofDays(3)),
                        "Re: Portfolio review - client asked about rebalancing options ahead of the meeting."),
                new ContextCandidate(SourceKind.GMAIL_THREAD, "gmail-thread-2", meetingStart.minus(Duration.ofDays(6)),
                        "Re: Document checklist - confirming which documents are still outstanding."));
    }
}
