package com.scrooge.crm.clientmanagement.infrastructure.maintenance;

import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutbox;
import com.scrooge.crm.clientmanagement.infrastructure.dispatch.AuditDeliveryDispatcher;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnNotWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Operator redrive of retained FAILED account audit events, ported from the retired Account
 * Management maintenance command. Runs only in a non-web, explicitly selected one-off maintenance
 * task, so it adds no network surface. Every identifier is validated before any event is changed so
 * a typo cannot leave a partial redrive.
 */
@Component
@ConditionalOnNotWebApplication
@ConditionalOnProperty(name = "crm.maintenance.command", havingValue = "redrive-account-audit-event")
public class AccountAuditRedriveCommand implements ApplicationRunner {

    private final AuditDeliveryDispatcher<AccountAuditOutbox> dispatcher;

    public AccountAuditRedriveCommand(AuditDeliveryDispatcher<AccountAuditOutbox> dispatcher) {
        this.dispatcher = dispatcher;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        List<String> values = arguments.getOptionValues("event-id");
        if (values == null || values.isEmpty()) {
            throw new IllegalArgumentException("maintenance command requires at least one --event-id");
        }
        List<UUID> eventIds = values.stream().map(AccountAuditRedriveCommand::eventId).toList();
        eventIds.forEach(dispatcher::redrive);
    }

    private static UUID eventId(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("--event-id must be a UUID", invalid);
        }
    }
}
