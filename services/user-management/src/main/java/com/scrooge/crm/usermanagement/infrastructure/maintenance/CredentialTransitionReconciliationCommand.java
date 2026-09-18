package com.scrooge.crm.usermanagement.infrastructure.maintenance;

import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.credential.CredentialTransitionReconciliationService;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnNotWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Runs only in a non-web, explicitly selected maintenance process. */
@Component
@ConditionalOnNotWebApplication
@ConditionalOnProperty(name = "crm.maintenance.command", havingValue = "reconcile-credential-transition")
public class CredentialTransitionReconciliationCommand implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(CredentialTransitionReconciliationCommand.class);
    private final CredentialTransitionReconciliationService reconciliations;

    public CredentialTransitionReconciliationCommand(CredentialTransitionReconciliationService reconciliations) {
        this.reconciliations = reconciliations;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        List<String> values = arguments.getOptionValues("user-id");
        if (values == null || values.size() != 1) {
            throw new IllegalArgumentException("maintenance command requires exactly one --user-id");
        }
        UUID userId;
        try {
            userId = UUID.fromString(values.getFirst());
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("--user-id must be a UUID", invalid);
        }
        reconciliations.reconcile(userId, CorrelationId.fresh());
        // A stable identifier is operationally useful and contains no credential material.
        log.info("Credential transition reconciliation requested for user {}", userId);
    }
}
