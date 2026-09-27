package com.scrooge.crm.accountmanagement.infrastructure.maintenance;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.scrooge.crm.accountmanagement.domain.AuditRedriveService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;

class AuditRedriveCommandTest {
	private final AuditRedriveService redrives = mock(AuditRedriveService.class);
	private final AuditRedriveCommand command = new AuditRedriveCommand(redrives);

	@Test
	void redrivesEachRequestedEvent() {
		UUID first = UUID.randomUUID();
		UUID second = UUID.randomUUID();

		command.run(new DefaultApplicationArguments("--event-id=" + first, "--event-id=" + second));

		verify(redrives).redrive(first);
		verify(redrives).redrive(second);
	}

	@Test
	void requiresAnEventId() {
		assertThatThrownBy(() -> command.run(new DefaultApplicationArguments()))
				.isInstanceOf(IllegalArgumentException.class);
		verifyNoInteractions(redrives);
	}

	@Test
	void validatesEveryIdBeforeRedrivingAny() {
		assertThatThrownBy(() -> command
				.run(new DefaultApplicationArguments("--event-id=" + UUID.randomUUID(), "--event-id=not-a-uuid")))
				.isInstanceOf(IllegalArgumentException.class);
		verifyNoInteractions(redrives);
	}
}
