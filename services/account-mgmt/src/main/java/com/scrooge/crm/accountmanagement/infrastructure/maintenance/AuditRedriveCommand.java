package com.scrooge.crm.accountmanagement.infrastructure.maintenance;

import com.scrooge.crm.accountmanagement.domain.AuditRedriveService;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnNotWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Operator redrive of retained FAILED audit events. Runs only in a non-web,
 * explicitly selected one-off maintenance task, so it adds no network surface.
 */
@Component
@ConditionalOnNotWebApplication
@ConditionalOnProperty(name = "crm.maintenance.command", havingValue = "redrive-audit-event")
public class AuditRedriveCommand implements ApplicationRunner {
	private final AuditRedriveService redrives;

	public AuditRedriveCommand(AuditRedriveService redrives) {
		this.redrives = redrives;
	}

	@Override
	public void run(ApplicationArguments arguments) {
		List<String> values = arguments.getOptionValues("event-id");
		if (values == null || values.isEmpty())
			throw new IllegalArgumentException("maintenance command requires at least one --event-id");
		// Validate every ID before changing any event, so a typo cannot leave a partial
		// redrive.
		List<UUID> eventIds = values.stream().map(AuditRedriveCommand::eventId).toList();
		eventIds.forEach(redrives::redrive);
	}

	private static UUID eventId(String value) {
		try {
			return UUID.fromString(value);
		} catch (IllegalArgumentException invalid) {
			throw new IllegalArgumentException("--event-id must be a UUID", invalid);
		}
	}
}
