package com.scrooge.crm.engagementoutreach.infrastructure.demo;

import com.scrooge.crm.engagementoutreach.domain.attempt.CallbackStatus;
import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import com.scrooge.crm.engagementoutreach.domain.attempt.Purpose;
import com.scrooge.crm.engagementoutreach.domain.client.ClosureReason;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

/**
 * The shape of {@code seed/outreach-demo.json}, written by {@code seed-tools/generate_seed.py}:
 * which Agent owns each demo client (demo mode's stand-in for Client Management), and the
 * outreach history the demo starts from. No names or other client facts. Dates are as of
 * {@code anchor}; the loader shifts them to today.
 */
public record SeedFixture(
        LocalDate anchor,
        String generatedBy,
        List<Agent> agents,
        List<Client> clients,
        List<Attempt> attempts,
        List<Closure> closures,
        List<Callback> callbacks) {

    public static final String LOCATION = "seed/outreach-demo.json";

    public record Agent(String agentId, String name) {
    }

    public record Client(UUID clientId, String owningAgentId) {
    }

    public record Attempt(
            UUID attemptId, UUID clientId, String agentId, Direction direction, Channel channel, Purpose purpose,
            Outcome outcome, Instant occurredAt, Instant callbackAt, Integer durationSec, String notes) {
    }

    public record Closure(
            UUID closureId, UUID clientId, ClosureReason reason, String closedBy, Instant closedAt,
            UUID sourceAttemptId) {
    }

    public record Callback(
            UUID callbackId, UUID clientId, String agentId, Instant dueAt, UUID sourceAttemptId,
            CallbackStatus status, UUID resolvedByAttemptId, Instant resolvedAt) {
    }

    /** Each seeded client's owning Agent. */
    public Map<UUID, String> owners() {
        return clients.stream().collect(Collectors.toUnmodifiableMap(Client::clientId, Client::owningAgentId));
    }

    /** The committed fixture, read with a plain mapper so it needs no Spring context. */
    public static SeedFixture read() {
        try (InputStream in = new ClassPathResource(LOCATION).getInputStream()) {
            return JsonMapper.builder().build().readValue(in, SeedFixture.class);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + LOCATION, e);
        }
    }
}
