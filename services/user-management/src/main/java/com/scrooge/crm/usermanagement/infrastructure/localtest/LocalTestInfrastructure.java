package com.scrooge.crm.usermanagement.infrastructure.localtest;

import com.scrooge.crm.usermanagement.domain.VerificationSecretPort;
import com.scrooge.crm.usermanagement.domain.bootstrap.RootBootstrapEmailPort;
import com.scrooge.crm.usermanagement.domain.credential.CredentialOperationResult;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandResult;
import com.scrooge.crm.usermanagement.domain.identity.IdentityProfile;
import com.scrooge.crm.usermanagement.domain.identity.IdentityProviderPort;
import com.scrooge.crm.usermanagement.domain.notification.NotificationPort;
import com.scrooge.crm.usermanagement.domain.notification.NotificationResult;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.core.annotation.Order;

/** Local-only provider state. It survives application restarts in the local PostgreSQL volume. */
@Configuration(proxyBeanMethods = false)
@Profile("local-test")
public class LocalTestInfrastructure {
    @Bean
    @Order(0)
    ApplicationRunner localProviderTables(JdbcTemplate jdbc) {
        return args -> {
            jdbc.execute("""
                create table if not exists user_management.local_identity (
                  user_id uuid primary key, email text not null, enabled boolean not null,
                  password_required boolean not null, totp_active boolean not null,
                  reset_code text
                )
                """);
            jdbc.execute("""
                create table if not exists user_management.local_mailbox (
                  id bigserial primary key, recipient text not null, kind text not null,
                  body text not null, created_at timestamptz not null default now()
                )
                """);
        };
    }

    @Bean
    RootBootstrapEmailPort localRootEmail() {
        return () -> "root@scrooge.local";
    }

    @Bean
    VerificationSecretPort localVerificationSecret() {
        return () -> "scrooge-local-test-verification-secret-only".getBytes(StandardCharsets.UTF_8);
    }

    @Bean
    NotificationPort localNotifications(JdbcTemplate jdbc) {
        return new NotificationPort() {
            @Override
            public NotificationResult sendEmailChangeCode(String address, String code, Instant expiresAt) {
                jdbc.update("insert into user_management.local_mailbox(recipient,kind,body) values(?,?,?)",
                        address, "EMAIL_CHANGE_CODE", code + " (expires " + expiresAt + ")");
                return NotificationResult.delivered();
            }

            @Override
            public NotificationResult sendEmailChangedNotice(String address, Instant changedAt) {
                jdbc.update("insert into user_management.local_mailbox(recipient,kind,body) values(?,?,?)",
                        address, "EMAIL_CHANGED", "Email changed at " + changedAt);
                return NotificationResult.delivered();
            }
        };
    }

    @Bean
    IdentityProviderPort localIdentityProvider(JdbcTemplate jdbc) {
        return new IdentityProviderPort() {
            @Override
            public IdentityCommandResult createUser(UUID userId, String email) {
                jdbc.update("""
                    insert into user_management.local_identity(user_id,email,enabled,password_required,totp_active)
                    values(?,?,true,true,false) on conflict (user_id) do nothing
                    """, userId, email);
                jdbc.update("insert into user_management.local_mailbox(recipient,kind,body) values(?,?,?)",
                        email, "INVITATION", "Local invitation for " + userId);
                return IdentityCommandResult.succeeded(userId.toString());
            }

            @Override
            public IdentityCommandResult resendInvitation(UUID userId) {
                return emailFor(userId).map(email -> {
                    jdbc.update("insert into user_management.local_mailbox(recipient,kind,body) values(?,?,?)",
                            email, "INVITATION", "Local invitation resent for " + userId);
                    return IdentityCommandResult.succeeded();
                }).orElseGet(IdentityCommandResult::profileMissing);
            }

            @Override
            public IdentityCommandResult disableUser(UUID userId) {
                return setEnabled(userId, false);
            }

            @Override
            public IdentityCommandResult enableUser(UUID userId) {
                return setEnabled(userId, true);
            }

            private IdentityCommandResult setEnabled(UUID userId, boolean enabled) {
                return jdbc.update("update user_management.local_identity set enabled=? where user_id=?", enabled, userId) == 1
                        ? IdentityCommandResult.succeeded() : IdentityCommandResult.profileMissing();
            }

            @Override
            public IdentityCommandResult activateEmail(UUID userId, String email) {
                return jdbc.update("update user_management.local_identity set email=? where user_id=?", email, userId) == 1
                        ? IdentityCommandResult.succeeded() : IdentityCommandResult.profileMissing();
            }

            @Override
            public IdentityCommandResult signOutEverywhere(UUID userId) {
                return emailFor(userId).isPresent() ? IdentityCommandResult.succeeded()
                        : IdentityCommandResult.profileMissing();
            }

            @Override
            public CredentialOperationResult setPermanentPassword(UUID userId, String newPassword) {
                if (newPassword == null || newPassword.length() < 8) {
                    return CredentialOperationResult.passwordPolicyRejected();
                }
                return jdbc.update("update user_management.local_identity set password_required=false,totp_active=true where user_id=?",
                        userId) == 1 ? CredentialOperationResult.succeeded()
                                : CredentialOperationResult.rejected("PROFILE_MISSING");
            }

            @Override
            public CredentialOperationResult requestPasswordReset(UUID userId) {
                return emailFor(userId).map(email -> {
                    String code = UUID.randomUUID().toString().substring(0, 8);
                    jdbc.update("update user_management.local_identity set reset_code=? where user_id=?", code, userId);
                    jdbc.update("insert into user_management.local_mailbox(recipient,kind,body) values(?,?,?)",
                            email, "PASSWORD_RESET_CODE", code);
                    return CredentialOperationResult.succeeded();
                }).orElseGet(() -> CredentialOperationResult.rejected("PROFILE_MISSING"));
            }

            @Override
            public IdentityCommandResult adminResetPassword(UUID userId) {
                return emailFor(userId).map(email -> {
                    jdbc.update("update user_management.local_identity set password_required=true where user_id=?", userId);
                    jdbc.update("insert into user_management.local_mailbox(recipient,kind,body) values(?,?,?)",
                            email, "ADMIN_PASSWORD_RESET", "Reset initiated");
                    return IdentityCommandResult.succeeded();
                }).orElseGet(IdentityCommandResult::profileMissing);
            }

            @Override
            public IdentityCommandResult deleteSoftwareToken(UUID userId) {
                return jdbc.update("update user_management.local_identity set totp_active=false where user_id=?", userId) == 1
                        ? IdentityCommandResult.succeeded() : IdentityCommandResult.profileMissing();
            }

            @Override
            public CredentialOperationResult confirmPasswordReset(UUID userId, String code, String newPassword) {
                if (newPassword == null || newPassword.length() < 8) {
                    return CredentialOperationResult.passwordPolicyRejected();
                }
                int changed = jdbc.update("""
                    update user_management.local_identity set reset_code=null,password_required=false
                    where user_id=? and reset_code=?
                    """, userId, code);
                return changed == 1 ? CredentialOperationResult.succeeded()
                        : CredentialOperationResult.resetCodeInvalid();
            }

            @Override
            public Optional<IdentityProfile> findUser(UUID userId) {
                return jdbc.query("""
                    select enabled,password_required,totp_active from user_management.local_identity where user_id=?
                    """, (rs, row) -> new IdentityProfile(userId.toString(), rs.getBoolean(1),
                            rs.getBoolean(2), rs.getBoolean(3)), userId).stream().findFirst();
            }

            private Optional<String> emailFor(UUID userId) {
                return jdbc.query("select email from user_management.local_identity where user_id=?",
                        (rs, row) -> rs.getString(1), userId).stream().findFirst();
            }
        };
    }
}
