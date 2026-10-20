package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDenialReason;
import java.util.Set;
import java.util.UUID;

/**
 * A server-owned local identity preset. The browser selects a preset by name only; it can never
 * supply its own subject, user id, role, scopes, or legal entity.
 */
public record LocalIdentityPreset(
    String id,
    String label,
    Kind kind,
    String role,
    UUID userId,
    Set<String> scopes,
    Expectation expectation,
    AuthorizationDenialReason denialReason,
    String description
) {

    public LocalIdentityPreset {
        scopes = Set.copyOf(scopes);
    }

    public enum Kind {
        HUMAN("human"),
        INTERNAL("internal");

        private final String wire;

        Kind(String wire) {
            this.wire = wire;
        }

        public String wire() {
            return wire;
        }
    }

    /** What the preset is designed to provoke, so negatives are distinguished rather than flattened. */
    public enum Expectation {
        GRANTED("granted"),
        FORBIDDEN("forbidden"),
        UNAUTHENTICATED("unauthenticated"),
        DEPENDENCY_FAILURE("dependency-failure");

        private final String wire;

        Expectation(String wire) {
            this.wire = wire;
        }

        public String wire() {
            return wire;
        }
    }
}
