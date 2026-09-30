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
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;

/**
 * Stub Gmail {@link ExternalContextPort}, active whenever the live
 * connector ({@code GoogleGmailExternalContextAdapter}) is not - the two
 * are mutually exclusive via {@code crm.copilot.gmail.enabled} so a
 * snapshot never gets both real and fixture Gmail context at once.
 *
 * <p>{@link #seed} lets a test or the demo replace the default with
 * specific fixtures for one client. Unseeded, {@link #gather} still returns
 * two realistic fixture threads (dated relative to {@code meetingStart})
 * rather than nothing, so a freshly-started app or an unseeded demo meeting
 * has something plausible for "Gmail" to show without any setup step.
 */
@Component
@ConditionalOnBooleanProperty(name = "crm.copilot.gmail.enabled", havingValue = false, matchIfMissing = true)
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

    @Override
    public String toolName() {
        return "search_gmail";
    }

    private static List<ContextCandidate> defaultFixtures(Instant meetingStart) {
        return List.of(
                new ContextCandidate(SourceKind.GMAIL_THREAD, "gmail-thread-1", meetingStart.minus(Duration.ofDays(3)),
                        "Re: Portfolio review - client asked about rebalancing options ahead of the meeting."),
                new ContextCandidate(SourceKind.GMAIL_THREAD, "gmail-thread-2", meetingStart.minus(Duration.ofDays(6)),
                        "Re: Document checklist - confirming which documents are still outstanding."));
    }
}
