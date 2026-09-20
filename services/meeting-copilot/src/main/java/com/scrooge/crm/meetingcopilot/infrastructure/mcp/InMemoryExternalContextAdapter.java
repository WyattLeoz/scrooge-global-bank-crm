package com.scrooge.crm.meetingcopilot.infrastructure.mcp;

import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import com.scrooge.crm.meetingcopilot.domain.external.ExternalContextPort;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Stub {@link ExternalContextPort}. Real Gmail/Calendar MCP connector
 * adapters land beside this one in Phase 9, behind the unchanged port; this
 * lets the pipeline run without Google credentials until then.
 *
 * <p>{@code meetingStart} is accepted but unused here - a real connector
 * needs it to scope its query; this stub already has everything seeded.
 */
@Component
public class InMemoryExternalContextAdapter implements ExternalContextPort {

    private final Map<UUID, List<ContextCandidate>> byClient = new ConcurrentHashMap<>();

    @Override
    public List<ContextCandidate> gather(UUID clientId, Instant meetingStart) {
        return byClient.getOrDefault(clientId, List.of());
    }

    public void seed(UUID clientId, List<ContextCandidate> candidates) {
        byClient.put(clientId, List.copyOf(candidates));
    }
}
