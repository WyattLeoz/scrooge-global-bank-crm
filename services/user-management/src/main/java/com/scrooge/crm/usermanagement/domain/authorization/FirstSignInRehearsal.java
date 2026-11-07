package com.scrooge.crm.usermanagement.domain.authorization;

import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.user.Role;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

/**
 * Runs one complete first sign-in, the check's slowest path, and then rolls it all back.
 *
 * <p>The first time the service writes a session, several parts of the persistence stack set
 * themselves up. A burst of first sign-ins arriving together all wait for that setup, so it is done
 * once at startup instead ({@code AuthorizationCheckWarmUp}). The user, session and login outbox
 * row created here never commit: the transaction is marked rollback-only before it returns, and
 * every write is to this service's own tables, so nothing reaches the audit trail, Cognito or any
 * other service.
 */
@Service
public class FirstSignInRehearsal {

    private final CrmUserRepository users;
    private final AuthorizationCheckService checks;
    private final Clock clock;

    public FirstSignInRehearsal(CrmUserRepository users, AuthorizationCheckService checks, Clock clock) {
        this.users = users;
        this.checks = checks;
        this.clock = clock;
    }

    /** @return whether the rehearsed check was granted, which it should always be */
    @Transactional
    public boolean rehearse() {
        TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        UUID id = UUID.randomUUID();
        Instant now = clock.instant();
        CrmUser user = CrmUser.invite(id, "Warm", "Up", "warm-up-" + id + "@invalid.example", Role.AGENT,
                now.minus(Duration.ofDays(1)));
        user.activate("warm-up-" + id, now.minus(Duration.ofHours(1)));
        users.saveAndFlush(user);
        return checks.check(new SessionIdentity("warm-up-" + id, "warm-up-" + id, now.minusSeconds(60)),
                new SessionActivity(true, false), CorrelationId.fresh()).granted();
    }
}
