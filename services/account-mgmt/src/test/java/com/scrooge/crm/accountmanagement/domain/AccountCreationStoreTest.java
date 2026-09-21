package com.scrooge.crm.accountmanagement.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AccountCreationStoreTest {
	@Test
	void replayIsFoundByTheAuthoritativeCrmUserId() {
		var audits = mock(AuditOutboxRepository.class);
		var store = new AccountCreationStore(mock(AccountRepository.class), audits,
				mock(ReservationCommitCommandRepository.class),
				Clock.fixed(Instant.parse("2026-09-21T00:00:00Z"), ZoneOffset.UTC));
		var userId = UUID.randomUUID();
		when(audits.findByOperationIdAndActionAndActorId("op", "ACCOUNT_CREATED", userId.toString()))
				.thenReturn(Optional.empty());

		assertThat(store.findReplay("op", userId, UUID.randomUUID())).isEmpty();
		verify(audits).findByOperationIdAndActionAndActorId("op", "ACCOUNT_CREATED", userId.toString());
	}
}
