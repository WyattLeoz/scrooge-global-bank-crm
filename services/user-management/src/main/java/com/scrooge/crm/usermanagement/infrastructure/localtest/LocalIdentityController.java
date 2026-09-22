package com.scrooge.crm.usermanagement.infrastructure.localtest;

import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Stands in for the Cognito hosted flow in which a user sets a password and enrols TOTP.
 * Onboarding and lost-TOTP recovery need that provider state before they can complete.
 */
@RestController
@Profile("local-test")
@RequestMapping("/api/v1/local-test/identities")
public class LocalIdentityController {
    private final JdbcTemplate jdbc;

    public LocalIdentityController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PostMapping("/{userId}/credential-setup")
    public ResponseEntity<Void> completeCredentialSetup(@PathVariable UUID userId) {
        int updated = jdbc.update("""
            update user_management.local_identity set password_required=false,totp_active=true where user_id=?
            """, userId);
        return updated == 1 ? ResponseEntity.noContent().build() : ResponseEntity.notFound().build();
    }
}
