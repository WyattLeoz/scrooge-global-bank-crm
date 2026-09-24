package com.scrooge.crm.accountmanagement.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AuditOutboxTest {
	private static final Instant NOW = Instant.parse("2026-09-21T00:00:00Z");

	@Test
	void newEventIsPendingAndImmediatelyEligible() {
		var event = event();

		assertThat(event.deliveryStatus()).isEqualTo(AuditDeliveryStatus.PENDING);
		assertThat(event.nextAttemptAt()).isEqualTo(NOW);
		assertThat(event.attempts()).isZero();
		assertThat(event.redriveCount()).isZero();
	}

	@Test
	void deliveredEventClearsFailureBookkeeping() {
		var event = event();
		event.attempted();
		event.retryAt(NOW.plusSeconds(5), "RETRYABLE_FAILURE");

		event.delivered(NOW.plusSeconds(5));

		assertThat(event.deliveryStatus()).isEqualTo(AuditDeliveryStatus.DELIVERED);
		assertThat(event.deliveredAt()).isEqualTo(NOW.plusSeconds(5));
		assertThat(event.lastErrorCategory()).isNull();
	}

	@Test
	void failedEventIsRetainedWithItsCategory() {
		var event = event();
		event.attempted();

		event.failed(NOW, "INTEGRITY_CONFLICT");

		assertThat(event.deliveryStatus()).isEqualTo(AuditDeliveryStatus.FAILED);
		assertThat(event.failedAt()).isEqualTo(NOW);
		assertThat(event.lastErrorCategory()).isEqualTo("INTEGRITY_CONFLICT");
		assertThat(event.attempts()).isEqualTo(1);
	}

	@Test
	void redriveReturnsAFailedEventToPendingWithAFreshAttemptBudget() {
		var event = event();
		event.attempted();
		event.failed(NOW, "RETRY_EXHAUSTED");

		event.redrive(NOW.plusSeconds(60));

		assertThat(event.deliveryStatus()).isEqualTo(AuditDeliveryStatus.PENDING);
		assertThat(event.attempts()).isZero();
		assertThat(event.redriveCount()).isEqualTo(1);
		assertThat(event.nextAttemptAt()).isEqualTo(NOW.plusSeconds(60));
		assertThat(event.failedAt()).isNull();
		assertThat(event.lastErrorCategory()).isNull();
	}

	@Test
	void settledEventsRejectFurtherDeliveryTransitions() {
		var delivered = event();
		delivered.delivered(NOW);
		var failed = event();
		failed.failed(NOW, "PERMANENT_REJECTION");

		for (var event : new AuditOutbox[]{delivered, failed}) {
			assertThatThrownBy(event::attempted).isInstanceOf(IllegalStateException.class);
			assertThatThrownBy(() -> event.delivered(NOW)).isInstanceOf(IllegalStateException.class);
			assertThatThrownBy(() -> event.retryAt(NOW, "RETRYABLE_FAILURE")).isInstanceOf(IllegalStateException.class);
			assertThatThrownBy(() -> event.failed(NOW, "RETRY_EXHAUSTED")).isInstanceOf(IllegalStateException.class);
		}
	}

	@Test
	void onlyFailedEventsCanBeRedriven() {
		var pending = event();
		var delivered = event();
		delivered.delivered(NOW);

		assertThatThrownBy(() -> pending.redrive(NOW)).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> delivered.redrive(NOW)).isInstanceOf(IllegalStateException.class);
	}

	private static AuditOutbox event() {
		return new AuditOutbox(UUID.randomUUID(), "operation", "correlation", UUID.randomUUID().toString(),
				UUID.randomUUID(), UUID.randomUUID(), "ACCOUNT_CREATED", "SUCCEEDED", NOW);
	}
}
