package com.scrooge.crm.usermanagement.domain.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CanonicalAuditEventTest {

    private static final UUID EVENT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID CLIENT_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID ACCOUNT_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final Instant OCCURRED_AT = Instant.parse("2026-09-21T00:00:00Z");

    @Test
    void identicalContentProducesAStableDigest() {
        CanonicalAuditEvent first = accountEvent("ACCOUNT_CREATED", ACCOUNT_ID);
        CanonicalAuditEvent retry = accountEvent("ACCOUNT_CREATED", ACCOUNT_ID);

        assertThat(retry.contentDigest()).isEqualTo(first.contentDigest());
    }

    @Test
    void changedCiphertextChangesTheDigest() {
        CanonicalAuditEvent first = clientEvent(new byte[] {1, 2, 3});
        CanonicalAuditEvent changed = clientEvent(new byte[] {1, 2, 4});

        assertThat(changed.contentDigest()).isNotEqualTo(first.contentDigest());
    }

    @Test
    void accountEventsRejectPayloadsAndMissingIdentifiers() {
        assertThatIllegalArgumentException().isThrownBy(() -> CanonicalAuditEvent.create(
                EVENT_ID, "key", AuditSourceService.ACCOUNT_MANAGEMENT, "SG", "correlation", "actor",
                null, CLIENT_ID, ACCOUNT_ID, "ACCOUNT_CREATED", AuditOutcome.SUCCEEDED, null, OCCURRED_AT,
                new CanonicalAuditPayload.Encrypted("key-1", new byte[] {1})));
        assertThatIllegalArgumentException().isThrownBy(() -> accountEvent("ACCOUNT_CREATED", null));
    }

    @Test
    void arbitraryReasonTextIsRejected() {
        assertThatIllegalArgumentException().isThrownBy(() -> CanonicalAuditEvent.create(
                EVENT_ID, "key", AuditSourceService.CLIENT_MANAGEMENT, "SG", "correlation", "actor",
                null, null, null, "CLIENT_AUTHORIZATION_CHECKED", AuditOutcome.DENIED,
                "session expired because user@example.test", OCCURRED_AT, CanonicalAuditPayload.none()));
    }

    @Test
    void externalPlaintextHasNoCanonicalPayloadVariant() {
        assertThat(CanonicalAuditPayload.class.getPermittedSubclasses())
                .extracting(Class::getSimpleName)
                .containsExactlyInAnyOrder("None", "Sanitized", "Encrypted");
    }

    private CanonicalAuditEvent accountEvent(String action, UUID accountId) {
        return CanonicalAuditEvent.create(EVENT_ID, "operation-1", AuditSourceService.ACCOUNT_MANAGEMENT,
                "SG", "correlation", "actor", null, CLIENT_ID, accountId, action, AuditOutcome.SUCCEEDED,
                null, OCCURRED_AT, CanonicalAuditPayload.none());
    }

    private CanonicalAuditEvent clientEvent(byte[] ciphertext) {
        return CanonicalAuditEvent.create(EVENT_ID, "operation-1", AuditSourceService.CLIENT_MANAGEMENT,
                "SG", "correlation", "actor", null, CLIENT_ID, null, "CLIENT_UPDATED",
                AuditOutcome.SUCCEEDED, null, OCCURRED_AT,
                new CanonicalAuditPayload.Encrypted("key-1", ciphertext));
    }
}
