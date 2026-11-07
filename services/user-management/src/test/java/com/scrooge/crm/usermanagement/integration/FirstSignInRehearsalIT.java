package com.scrooge.crm.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.authorization.FirstSignInRehearsal;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestConstructor;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The startup rehearsal of a first sign-in really signs in, and leaves no user, session or login behind. */
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@Import(AuditDispatchTestConfiguration.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
class FirstSignInRehearsalIT {

    private final FirstSignInRehearsal rehearsal;
    private final CrmUserRepository users;
    private final CrmSessionRepository sessions;
    private final AuditOutboxRepository outbox;
    private final AuditDispatchTestConfiguration.AdvancingClock clock;

    FirstSignInRehearsalIT(FirstSignInRehearsal rehearsal, CrmUserRepository users, CrmSessionRepository sessions,
            AuditOutboxRepository outbox, AuditDispatchTestConfiguration.AdvancingClock clock) {
        this.rehearsal = rehearsal;
        this.users = users;
        this.sessions = sessions;
        this.outbox = outbox;
        this.clock = clock;
    }

    @Test
    void aRehearsalIsGrantedAndRolledBack() {
        clock.reset(Instant.parse("2026-11-07T08:00:00Z"));
        long usersBefore = users.count();
        long sessionsBefore = sessions.count();
        long outboxBefore = outbox.count();

        assertThat(rehearsal.rehearse()).isTrue();

        assertThat(users.count()).isEqualTo(usersBefore);
        assertThat(sessions.count()).isEqualTo(sessionsBefore);
        assertThat(outbox.count()).isEqualTo(outboxBefore);
    }
}
