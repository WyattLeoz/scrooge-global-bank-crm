package com.scrooge.crm.meetingcopilot.infrastructure.crm;

import com.scrooge.crm.meetingcopilot.domain.context.ClientDirectoryPort;
import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Stub {@link ClientDirectoryPort}, per Phase 0 decision 2's stub-then-real
 * pattern: CRM Client/Profile Service is not part of this repository, so
 * this adapter stands in until it exists, swapped behind the unchanged port.
 *
 * <p>{@link #seed} lets a test or the Phase 10 demo populate a client's
 * gathered context; with nothing seeded, {@link #gather} returns no
 * candidates rather than throwing, so an unseeded client degrades to an
 * empty snapshot instead of failing assembly.
 */
@Component
public class InMemoryClientDirectoryAdapter implements ClientDirectoryPort {

    private final Map<UUID, List<ContextCandidate>> byClient = new ConcurrentHashMap<>();

    @Override
    public List<ContextCandidate> gather(UUID clientId) {
        return byClient.getOrDefault(clientId, List.of());
    }

    public void seed(UUID clientId, List<ContextCandidate> candidates) {
        byClient.put(clientId, List.copyOf(candidates));
    }
}
