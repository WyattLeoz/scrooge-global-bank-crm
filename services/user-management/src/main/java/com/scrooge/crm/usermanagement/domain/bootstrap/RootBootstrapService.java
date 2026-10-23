package com.scrooge.crm.usermanagement.domain.bootstrap;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservation;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservationRepository;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.user.Role;

import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandKey;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandType;

import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditPayload;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Private maintenance operation that creates the root identities named in the bootstrap secret.
 * Several roots may exist. Re-running is safe: an email that already belongs to a root is left as it
 * is, and an email held by any other account is skipped and reported rather than turned into a root.
 * Roots are only ever created here; invitation and promotion still never grant ROOT_ADMIN.
 */
@Service
public class RootBootstrapService {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(RootBootstrapService.class);
    private final RootBootstrapEmailPort email;
    private final CrmUserRepository users;
    private final CrmEmailReservationRepository reservations;
    private final IdentityCommandService commands;
    private final AuditAppendService audit;
    private final Clock clock;
    public RootBootstrapService(RootBootstrapEmailPort email, CrmUserRepository users, CrmEmailReservationRepository reservations, IdentityCommandService commands, AuditAppendService audit, Clock clock) { this.email=email; this.users=users; this.reservations=reservations; this.commands=commands; this.audit=audit; this.clock=clock; }

    /** Returns the ids of every configured root, created now or already present. */
    @Transactional
    public java.util.List<UUID> bootstrap() {
        java.util.List<String> addresses = email.rootEmails();
        if (addresses == null || addresses.isEmpty() || addresses.stream().anyMatch(a -> a == null || a.isBlank())) {
            throw new IllegalStateException("root bootstrap email secret is missing");
        }
        java.util.List<UUID> roots = new java.util.ArrayList<>();
        for (String address : addresses) {
            String normalized = CrmUser.normalizeEmail(address);
            var existing = users.findByEmailNormalized(normalized);
            if (existing.isPresent()) {
                if (existing.get().role() == Role.ROOT_ADMIN) {
                    roots.add(existing.get().id());
                } else {
                    log.warn("Root bootstrap skipped a configured email already held by a non-root account {}", existing.get().id());
                }
                continue;
            }
            if (reservations.findByEmailNormalizedForUpdate(normalized).isPresent()) {
                log.warn("Root bootstrap skipped a configured email that is reserved by a former account");
                continue;
            }
            roots.add(create(address));
        }
        return roots;
    }

    private UUID create(String address) {
        var now=clock.instant().truncatedTo(ChronoUnit.MICROS);
        CrmUser root=users.saveAndFlush(CrmUser.bootstrapRoot(UUID.randomUUID(), "Root", "Administrator", address, now));
        reservations.saveAndFlush(CrmEmailReservation.retained(root.email(), root.id(), now));
        commands.enqueue(root.id(), IdentityCommandType.CREATE_USER, IdentityCommandKey.once(IdentityCommandType.CREATE_USER, root.id()));
        audit.append(AuditIdempotencyKey.forRequest(AuditAction.USER_CREATED, "root-bootstrap:" + root.id()), AuditAction.USER_CREATED, AuditOutcome.SUCCEEDED, null, root.id(), CorrelationId.fresh(), AuditPayload.empty());
        return root.id();
    }
}
