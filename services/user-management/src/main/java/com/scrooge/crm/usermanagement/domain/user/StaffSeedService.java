package com.scrooge.crm.usermanagement.domain.user;

import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandKey;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandType;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Private maintenance operation, run with root bootstrap, that invites the configured Agents and
 * Admins on a fresh environment. Each account is created exactly as an invitation creates it - user
 * row, email reservation, Cognito create command, USER_CREATED audit - with no acting user, like root
 * bootstrap. Re-running is safe: an email that already has an account, or is reserved by a former
 * one, is skipped. It never creates a root and never changes an existing account.
 */
@Service
public class StaffSeedService {

    private static final Logger log = LoggerFactory.getLogger(StaffSeedService.class);

    private final StaffSeedPort staff;
    private final CrmUserRepository users;
    private final CrmEmailReservationRepository reservations;
    private final IdentityCommandService commands;
    private final AuditAppendService audit;
    private final Clock clock;

    public StaffSeedService(StaffSeedPort staff, CrmUserRepository users, CrmEmailReservationRepository reservations,
                            IdentityCommandService commands, AuditAppendService audit, Clock clock) {
        this.staff = staff;
        this.users = users;
        this.reservations = reservations;
        this.commands = commands;
        this.audit = audit;
        this.clock = clock;
    }

    /** Returns the ids of the accounts created now; existing ones are not repeated. */
    @Transactional
    public List<UUID> seed() {
        List<UUID> created = new ArrayList<>();
        for (NewUser entry : staff.staff()) {
            String normalized = CrmUser.normalizeEmail(entry.email());
            if (users.existsByEmailNormalized(normalized) || reservations.findByEmailNormalizedForUpdate(normalized).isPresent()) {
                continue;
            }
            var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
            CrmUser user = users.saveAndFlush(CrmUser.invite(UUID.randomUUID(), entry.name().firstName(),
                    entry.name().lastName(), entry.email(), entry.role(), now));
            reservations.saveAndFlush(CrmEmailReservation.retained(user.email(), user.id(), now));
            commands.enqueue(user.id(), IdentityCommandType.CREATE_USER,
                    IdentityCommandKey.once(IdentityCommandType.CREATE_USER, user.id()));
            audit.append(AuditIdempotencyKey.forRequest(AuditAction.USER_CREATED, "staff-seed:" + user.id()),
                    AuditAction.USER_CREATED, AuditOutcome.SUCCEEDED, null, user.id(), CorrelationId.fresh(),
                    UserInvitationService.creationPayload(entry));
            created.add(user.id());
        }
        log.info("Staff seed created {} account(s) of {} configured", created.size(), staff.staff().size());
        return created;
    }
}
