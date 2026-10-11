package com.scrooge.crm.meetingcopilot.support;

import com.scrooge.crm.meetingcopilot.domain.context.ClientContact;
import com.scrooge.crm.meetingcopilot.domain.context.ClientDirectoryPort;
import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * A FAKE {@link ClientDirectoryPort}: whatever a test seeds, nothing from any
 * CRM. It exists so unit and integration tests can exercise the copilot's own
 * logic; a test using it says nothing about how client-management or
 * account-management actually behave - that is
 * {@code RestClientDirectoryAdapterTest}'s job, against a mocked HTTP boundary.
 *
 * <p>Test sources only. {@code @Primary} makes it win over the real adapter in
 * any full Spring context (the real one is still built, but never called).
 */
@Component
@Primary
public class FakeClientDirectory implements ClientDirectoryPort {

    private final Map<UUID, List<ContextCandidate>> candidatesByClient = new ConcurrentHashMap<>();
    private final Map<UUID, ClientContact> contactByClient = new ConcurrentHashMap<>();

    public FakeClientDirectory seed(UUID clientId, ClientContact contact, List<ContextCandidate> candidates) {
        contactByClient.put(clientId, contact);
        candidatesByClient.put(clientId, List.copyOf(candidates));
        return this;
    }

    @Override
    public List<ContextCandidate> gather(UUID clientId) {
        return candidatesByClient.getOrDefault(clientId, List.of());
    }

    @Override
    public Optional<ClientContact> contact(UUID clientId) {
        return Optional.ofNullable(contactByClient.get(clientId));
    }
}
