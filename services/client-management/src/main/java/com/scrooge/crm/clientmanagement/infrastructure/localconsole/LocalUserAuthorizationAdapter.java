package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

import com.scrooge.crm.clientmanagement.domain.security.AuthorizationCheck;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDecision;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDenialReason;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDependencyException;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationFailureReason;
import com.scrooge.crm.clientmanagement.domain.security.CurrentUserAuthorizationPort;
import com.scrooge.crm.clientmanagement.domain.security.UserAccountStatus;
import com.scrooge.crm.clientmanagement.domain.security.UserRole;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Local replacement for the live User Management authorization adapter. It returns fixed,
 * server-owned decisions derived from the selected preset, so domain rules, mutation rechecks and
 * problem responses stay active without calling out to User Management. Active only under the
 * {@code local-console} profile; the production adapter is untouched.
 */
@Component
@Primary
@Profile("local-console")
public class LocalUserAuthorizationAdapter implements CurrentUserAuthorizationPort {

    private final LocalIdentityCatalog catalog;
    private final Clock clock;

    public LocalUserAuthorizationAdapter(LocalIdentityCatalog catalog, Clock clock) {
        this.catalog = catalog;
        this.clock = clock;
    }

    @Override
    public AuthorizationDecision check(AuthorizationCheck check) {
        LocalIdentityPreset preset = catalog.findBySubject(check.subject())
            .orElseThrow(() -> new UnknownLocalIdentityException(check.subject()));
        Instant checkedAt = clock.instant();

        return switch (preset.expectation()) {
            case DEPENDENCY_FAILURE -> throw new AuthorizationDependencyException(
                AuthorizationFailureReason.DEPENDENCY_UNAVAILABLE, null);
            case UNAUTHENTICATED -> denied(AuthorizationDenialReason.SESSION_UNKNOWN, checkedAt);
            case FORBIDDEN -> {
                if (preset.denialReason() != null) {
                    yield denied(preset.denialReason(), checkedAt);
                }
                // A role-based denial keeps the role so the caller records ROLE_NOT_AGENT.
                yield new AuthorizationDecision(true, preset.userId(), role(preset).orElseThrow(),
                    UserAccountStatus.ACTIVE, null, checkedAt);
            }
            case GRANTED -> new AuthorizationDecision(true, preset.userId(), role(preset).orElseThrow(),
                UserAccountStatus.ACTIVE, null, checkedAt);
        };
    }

    private static AuthorizationDecision denied(AuthorizationDenialReason reason, Instant checkedAt) {
        return new AuthorizationDecision(false, null, null, null, reason, checkedAt);
    }

    private static Optional<UserRole> role(LocalIdentityPreset preset) {
        if (preset.role() == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(UserRole.valueOf(preset.role()));
        } catch (IllegalArgumentException exception) {
            return Optional.empty();
        }
    }
}
