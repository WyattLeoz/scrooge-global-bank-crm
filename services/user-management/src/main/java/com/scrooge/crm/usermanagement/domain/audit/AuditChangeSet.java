package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.ActorAuthorizationException;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationSnapshot;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizedTarget;
import com.scrooge.crm.usermanagement.domain.authorization.MutationAuthorizationService;
import com.scrooge.crm.usermanagement.domain.authorization.OperationNotPermittedException;
import com.scrooge.crm.usermanagement.domain.authorization.UserOperation;
import com.scrooge.crm.usermanagement.domain.authorization.UserPermissionPolicy;
import com.scrooge.crm.usermanagement.domain.session.CrmSession;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.session.LogoutService;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.session.SessionLifecycleService;
import com.scrooge.crm.usermanagement.domain.session.SessionPolicy;
import com.scrooge.crm.usermanagement.domain.session.SessionStatus;
import com.scrooge.crm.usermanagement.domain.session.SessionTerminationReason;
import com.scrooge.crm.usermanagement.domain.session.SessionValidity;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The sanitised before/after values of one audited operation.
 *
 * <p>At most one change per field, ordered by {@link AuditField} declaration order
 * rather than insertion order. That makes {@link #asJson()} - and therefore
 * {@link AuditEvent#contentDigest()} - identical for two equal sets assembled in
 * different orders, which is what lets the final audit store tell an identical retry
 * from a conflicting replacement.
 *
 * <p>An empty set means there is nothing to audit. Callers use {@link #isEmpty()} to
 * honour the rule that a no-op update emits no audit event.
 */
public final class AuditChangeSet {

    private static final AuditChangeSet EMPTY = new AuditChangeSet(new EnumMap<>(AuditField.class));

    private final Map<AuditField, AuditChange> changes;

    private AuditChangeSet(Map<AuditField, AuditChange> changes) {
        this.changes = changes;
    }

    public static AuditChangeSet empty() {
        return EMPTY;
    }

    public static AuditChangeSet of(AuditChange... changes) {
        Objects.requireNonNull(changes, "changes must not be null");
        AuditChangeSet result = EMPTY;
        for (AuditChange change : changes) {
            result = result.with(change);
        }
        return result;
    }

    /**
     * Returns a new set including {@code change}.
     *
     * @throws IllegalArgumentException if this set already records that field, which
     *         would mean two different answers for what one value became
     */
    public AuditChangeSet with(AuditChange change) {
        Objects.requireNonNull(change, "change must not be null");
        if (changes.containsKey(change.field())) {
            throw new IllegalArgumentException("change set already records " + change.field());
        }
        Map<AuditField, AuditChange> extended = new EnumMap<>(changes);
        extended.put(change.field(), change);
        return new AuditChangeSet(extended);
    }

    public boolean isEmpty() {
        return changes.isEmpty();
    }

    public int size() {
        return changes.size();
    }

    /**
     * The changes, in {@link AuditField} declaration order.
     *
     * <p>No sorting is needed: an {@link EnumMap} iterates in key ordinal order, so
     * the backing map already holds that ordering for free.
     */
    public List<AuditChange> changes() {
        return List.copyOf(changes.values());
    }

    /**
     * Serialises to a JSON object of {@code {"FIELD":{"before":"x","after":"y"}}}.
     *
     * <p>Hand-written rather than delegating to Jackson. Three reasons: it keeps a
     * JSON library out of {@code domain}, which the layering rules would otherwise
     * have to permit; the output is deterministic, which the content digest depends
     * on; and it cannot reflect over an entity and serialise a field nobody
     * intended. Escaping is strict, so a value can never terminate its own string
     * and inject structure.
     */
    public String asJson() {
        StringBuilder json = new StringBuilder("{");
        boolean first = true;
        for (AuditChange change : changes()) {
            if (!first) {
                json.append(',');
            }
            first = false;
            json.append('"').append(change.field().name()).append("\":{\"before\":");
            appendEscaped(json, change.before());
            json.append(",\"after\":");
            appendEscaped(json, change.after());
            json.append('}');
        }
        return json.append('}').toString();
    }

    private static void appendEscaped(StringBuilder json, String value) {
        json.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> json.append("\\\"");
                case '\\' -> json.append("\\\\");
                case '\n' -> json.append("\\n");
                case '\r' -> json.append("\\r");
                case '\t' -> json.append("\\t");
                case '\b' -> json.append("\\b");
                case '\f' -> json.append("\\f");
                default -> {
                    if (c < 0x20) {
                        json.append(String.format("\\u%04x", (int) c));
                    } else {
                        json.append(c);
                    }
                }
            }
        }
        json.append('"');
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof AuditChangeSet that && changes.equals(that.changes);
    }

    @Override
    public int hashCode() {
        return changes.hashCode();
    }

    /** Field names only. The values are audit content and never appear in a log line. */
    @Override
    public String toString() {
        return "AuditChangeSet" + changes.keySet();
    }
}
