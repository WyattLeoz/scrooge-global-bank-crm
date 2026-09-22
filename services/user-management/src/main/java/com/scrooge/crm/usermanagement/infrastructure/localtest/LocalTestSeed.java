package com.scrooge.crm.usermanagement.infrastructure.localtest;

import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservation;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservationRepository;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.user.Role;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** Deterministic local identities for the browser role switcher. */
@Configuration(proxyBeanMethods = false)
@Profile("local-test")
public class LocalTestSeed {
    public static final UUID ROOT_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    public static final UUID ADMIN_ID = UUID.fromString("00000000-0000-4000-8000-000000000002");
    public static final UUID AGENT_ID = UUID.fromString("00000000-0000-4000-8000-000000000003");

    @Bean
    @Order(1)
    ApplicationRunner seedLocalUsers(LocalUserSeeder seeder) {
        return args -> seeder.seed();
    }

    @org.springframework.stereotype.Service
    @Profile("local-test")
    public static class LocalUserSeeder {
        private final CrmUserRepository users;
        private final CrmEmailReservationRepository reservations;
        private final JdbcTemplate jdbc;

        public LocalUserSeeder(CrmUserRepository users, CrmEmailReservationRepository reservations, JdbcTemplate jdbc) {
            this.users = users;
            this.reservations = reservations;
            this.jdbc = jdbc;
        }

        @Transactional
        public void seed() {
            seedOne(ROOT_ID, "Root", "Administrator", "root@scrooge.local", Role.ROOT_ADMIN);
            seedOne(ADMIN_ID, "Demo", "Administrator", "admin@scrooge.local", Role.ADMIN);
            seedOne(AGENT_ID, "Demo", "Agent", "agent@scrooge.local", Role.AGENT);
        }

        private void seedOne(UUID id, String first, String last, String email, Role role) {
            if (users.existsById(id)) {
                return;
            }
            Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
            CrmUser user = role == Role.ROOT_ADMIN
                    ? CrmUser.bootstrapRoot(id, first, last, email, now)
                    : CrmUser.invite(id, first, last, email, role, now);
            user.bindIdentitySubject(id.toString(), now);
            user.activate(id.toString(), now);
            users.saveAndFlush(user);
            reservations.saveAndFlush(CrmEmailReservation.retained(email, id, now));
            jdbc.update("""
                insert into user_management.local_identity(user_id,email,enabled,password_required,totp_active)
                values(?,?,true,false,true) on conflict (user_id) do nothing
                """, id, email);
        }
    }
}
