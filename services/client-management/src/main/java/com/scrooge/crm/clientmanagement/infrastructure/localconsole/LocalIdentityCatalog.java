package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDenialReason;
import com.scrooge.crm.clientmanagement.infrastructure.config.CognitoProperties;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * The allowlisted registry of local identity presets. Presets are built from trusted configuration
 * (Cognito scope strings) and fixed server-owned identifiers; nothing here is derived from a
 * browser request.
 */
@Component
public class LocalIdentityCatalog {

    private static final String ENGINE = "local-console";

    private final Map<String, LocalIdentityPreset> presets;

    public LocalIdentityCatalog(CognitoProperties scopes) {
        String clientsRead = scopes.scopes().clientsRead();
        String clientsWrite = scopes.scopes().clientsWrite();
        String accountsRead = scopes.scopes().accountsRead();
        String accountsWrite = scopes.scopes().accountsWrite();
        String internalAccess = scopes.scopes().internalAccess();

        Set<String> humanFull = Set.of(clientsRead, clientsWrite, accountsRead, accountsWrite);
        Set<String> readOnly = Set.of(clientsRead, accountsRead);
        Set<String> writeOnly = Set.of(clientsWrite, accountsWrite);

        List<LocalIdentityPreset> list = List.of(
            human("agent.active-assigned", "Active assigned agent", "AGENT", "00000000-0000-0000-0000-0000000000a1",
                humanFull, LocalIdentityPreset.Expectation.GRANTED, null,
                "Active agent that owns the assigned fixture clients."),
            human("agent.active-unassigned", "Active unassigned agent", "AGENT", "00000000-0000-0000-0000-0000000000a2",
                humanFull, LocalIdentityPreset.Expectation.GRANTED, null,
                "Active agent with no assigned clients; ownership checks still apply."),
            human("agent.other-entity", "Agent of another legal entity", "AGENT", "00000000-0000-0000-0000-0000000000a3",
                humanFull, LocalIdentityPreset.Expectation.FORBIDDEN, AuthorizationDenialReason.ACCOUNT_UNKNOWN,
                "Authenticated but not authorized for this deployment's legal entity."),
            human("agent.suspended", "Suspended agent", "AGENT", "00000000-0000-0000-0000-0000000000a4",
                humanFull, LocalIdentityPreset.Expectation.FORBIDDEN, AuthorizationDenialReason.ACCOUNT_NOT_ACTIVE,
                "Account is not active; requests fail closed with 403."),
            human("admin", "Admin", "ADMIN", "00000000-0000-0000-0000-0000000000a5",
                humanFull, LocalIdentityPreset.Expectation.FORBIDDEN, null,
                "Admin role is not an agent; the agent-only API denies it with 403."),
            human("root-admin", "Root Admin", "ROOT_ADMIN", "00000000-0000-0000-0000-0000000000a6",
                humanFull, LocalIdentityPreset.Expectation.FORBIDDEN, null,
                "Root Admin role is not an agent; the agent-only API denies it with 403."),
            human("scope.missing-read", "Missing read scope", "AGENT", "00000000-0000-0000-0000-0000000000a7",
                writeOnly, LocalIdentityPreset.Expectation.FORBIDDEN, null,
                "Holds write but not read scope; read endpoints return 403 insufficient-scope."),
            human("scope.missing-write", "Missing write scope", "AGENT", "00000000-0000-0000-0000-0000000000a8",
                readOnly, LocalIdentityPreset.Expectation.FORBIDDEN, null,
                "Holds read but not write scope; mutations return 403 insufficient-scope."),
            new LocalIdentityPreset("session.expired", "Expired session", LocalIdentityPreset.Kind.HUMAN, null, null,
                Set.of(), LocalIdentityPreset.Expectation.UNAUTHENTICATED, null,
                "No usable session; requests return 401 authentication-required."),
            human("session.rejected", "Rejected session", "AGENT", "00000000-0000-0000-0000-0000000000a9",
                humanFull, LocalIdentityPreset.Expectation.FORBIDDEN, AuthorizationDenialReason.SESSION_EXPIRED_ABSOLUTE,
                "Current session was rejected; requests return 401 session-not-authorized."),
            human("auth.dependency-failure", "Authorization dependency failure", "AGENT", "00000000-0000-0000-0000-0000000000aa",
                humanFull, LocalIdentityPreset.Expectation.DEPENDENCY_FAILURE,
                AuthorizationDenialReason.ACCOUNT_UNKNOWN,
                "User Management authorization is unavailable; requests fail closed with 503."),
            new LocalIdentityPreset("auth.missing-identity", "Missing identity", LocalIdentityPreset.Kind.HUMAN, null, null,
                Set.of(), LocalIdentityPreset.Expectation.UNAUTHENTICATED, null,
                "No local identity header; requests return 401 authentication-required."),
            machine("internal.machine", "Internal machine identity", Set.of(internalAccess),
                LocalIdentityPreset.Expectation.GRANTED,
                "Machine identity holding the internal scope; drives /internal exercises."),
            machine("internal.missing-scope", "Internal identity without scope", Set.of(),
                LocalIdentityPreset.Expectation.FORBIDDEN,
                "Machine identity missing internal.access; /internal requests return 403.")
        );

        this.presets = list.stream().collect(
            java.util.stream.Collectors.toUnmodifiableMap(LocalIdentityPreset::id, preset -> preset)
        );
    }

    private static LocalIdentityPreset human(
        String id,
        String label,
        String role,
        String userId,
        Set<String> scopes,
        LocalIdentityPreset.Expectation expectation,
        AuthorizationDenialReason denialReason,
        String description
    ) {
        return new LocalIdentityPreset(id, label, LocalIdentityPreset.Kind.HUMAN, role, UUID.fromString(userId),
            scopes, expectation, denialReason, description);
    }

    private static LocalIdentityPreset machine(
        String id,
        String label,
        Set<String> scopes,
        LocalIdentityPreset.Expectation expectation,
        String description
    ) {
        return new LocalIdentityPreset(id, label, LocalIdentityPreset.Kind.INTERNAL, "MACHINE",
            UUID.fromString("00000000-0000-0000-0000-0000000000ff"), scopes, expectation, null, description);
    }

    public List<LocalIdentityPreset> list() {
        return List.copyOf(presets.values());
    }

    public Optional<LocalIdentityPreset> find(String id) {
        return id == null ? Optional.empty() : Optional.ofNullable(presets.get(id));
    }

    /** Resolves a preset by its fixed server-owned user id (the authenticated subject). */
    public Optional<LocalIdentityPreset> findBySubject(String subject) {
        if (subject == null) {
            return Optional.empty();
        }
        return presets.values().stream()
            .filter(preset -> subject.equals(preset.id())
                || (preset.userId() != null && subject.equals(preset.userId().toString())))
            .findFirst();
    }

    public LocalIdentityPreset require(String id) {
        return find(id).orElseThrow(() -> new UnknownLocalIdentityException(id));
    }

    public String engine() {
        return ENGINE;
    }
}
