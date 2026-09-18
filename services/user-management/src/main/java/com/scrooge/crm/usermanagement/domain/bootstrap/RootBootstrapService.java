package com.scrooge.crm.usermanagement.domain.bootstrap;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.user.*;

import com.scrooge.crm.usermanagement.domain.user.*;

import com.scrooge.crm.usermanagement.domain.identity.*;

import com.scrooge.crm.usermanagement.domain.audit.*;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Private maintenance operation that creates the immutable singleton root identity. */
@Service
public class RootBootstrapService {
    private final RootBootstrapEmailPort email;
    private final CrmUserRepository users;
    private final CrmEmailReservationRepository reservations;
    private final IdentityCommandService commands;
    private final AuditAppendService audit;
    private final Clock clock;
    public RootBootstrapService(RootBootstrapEmailPort email, CrmUserRepository users, CrmEmailReservationRepository reservations, IdentityCommandService commands, AuditAppendService audit, Clock clock) { this.email=email; this.users=users; this.reservations=reservations; this.commands=commands; this.audit=audit; this.clock=clock; }
    @Transactional
    public UUID bootstrap() {
        return users.findByRole(Role.ROOT_ADMIN).map(CrmUser::id).orElseGet(this::create);
    }
    private UUID create() {
        var now=clock.instant().truncatedTo(ChronoUnit.MICROS);
        String address=email.rootEmail();
        if (address == null || address.isBlank()) {
            throw new IllegalStateException("root bootstrap email secret is missing");
        }
        CrmUser root=users.saveAndFlush(CrmUser.bootstrapRoot(UUID.randomUUID(), "Root", "Administrator", address, now));
        reservations.saveAndFlush(CrmEmailReservation.retained(root.email(), root.id(), now));
        commands.enqueue(root.id(), IdentityCommandType.CREATE_USER, IdentityCommandKey.once(IdentityCommandType.CREATE_USER, root.id()));
        audit.append(AuditIdempotencyKey.forRequest(AuditAction.USER_CREATED, "root-bootstrap:" + root.id()), AuditAction.USER_CREATED, AuditOutcome.SUCCEEDED, null, root.id(), CorrelationId.fresh(), AuditPayload.empty());
        return root.id();
    }
}
