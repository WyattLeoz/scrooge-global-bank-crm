package com.scrooge.crm.usermanagement.infrastructure.maintenance;

import com.scrooge.crm.usermanagement.domain.bootstrap.RootBootstrapEmailPort;
import com.scrooge.crm.usermanagement.domain.VerificationSecretPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnNotWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Non-web maintenance validation after Secrets Manager rotation. */
@Component
@ConditionalOnNotWebApplication
@ConditionalOnProperty(name = "crm.maintenance.command", havingValue = "refresh-secrets")
public class SecretRefreshCommand implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(SecretRefreshCommand.class);
    private final VerificationSecretPort verification;
    private final RootBootstrapEmailPort rootEmail;

    public SecretRefreshCommand(VerificationSecretPort verification, RootBootstrapEmailPort rootEmail) {
        this.verification = verification;
        this.rootEmail = rootEmail;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        if (!arguments.getNonOptionArgs().isEmpty() || !arguments.getOptionNames().isEmpty()) {
            throw new IllegalArgumentException("refresh-secrets accepts no arguments");
        }
        if (verification.verificationSecret().length == 0 || rootEmail.rootEmails().isEmpty()) {
            throw new IllegalStateException("configured secret is empty");
        }
        log.info("Configured Secrets Manager values refreshed successfully");
    }
}
