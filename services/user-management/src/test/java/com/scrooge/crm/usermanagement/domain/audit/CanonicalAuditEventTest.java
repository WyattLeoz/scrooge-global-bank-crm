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
    private static final UUID TRANSACTION_ID = UUID.fromString("44444444-4444-4444-8444-444444444444");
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
    void clientManagementOwnsConsolidatedAccountEvents() {
        CanonicalAuditEvent event = CanonicalAuditEvent.create(
                EVENT_ID, "key", AuditSourceService.CLIENT_MANAGEMENT, "SG", "correlation", "actor",
                null, CLIENT_ID, ACCOUNT_ID, "ACCOUNT_CREATED", AuditOutcome.SUCCEEDED, null, OCCURRED_AT,
                CanonicalAuditPayload.none());

        assertThat(event.sourceService()).isEqualTo(AuditSourceService.CLIENT_MANAGEMENT);
        assertThat(event.accountId()).isEqualTo(ACCOUNT_ID);
    }

    @Test
    void clientNoteChangesAreClientEventsWithEncryptedPayloads() {
        for (String action : new String[] {"CLIENT_NOTE_ADDED", "CLIENT_NOTE_UPDATED", "CLIENT_NOTE_DELETED"}) {
            CanonicalAuditEvent event = CanonicalAuditEvent.create(
                    EVENT_ID, "key", AuditSourceService.CLIENT_MANAGEMENT, "SG", "correlation", "actor",
                    null, CLIENT_ID, null, action, AuditOutcome.SUCCEEDED, null, OCCURRED_AT,
                    new CanonicalAuditPayload.Encrypted("key-1", new byte[] {1}));

            assertThat(event.action()).isEqualTo(action);
        }
        assertThatIllegalArgumentException().isThrownBy(() -> CanonicalAuditEvent.create(
                EVENT_ID, "key", AuditSourceService.CLIENT_MANAGEMENT, "SG", "correlation", "actor",
                null, null, null, "CLIENT_NOTE_ADDED", AuditOutcome.SUCCEEDED, null, OCCURRED_AT,
                new CanonicalAuditPayload.Encrypted("key-1", new byte[] {1})));
    }

    @Test
    void sendingAVerificationLinkIsAClientEventWithAnEncryptedPayload() {
        CanonicalAuditEvent event = CanonicalAuditEvent.create(
                EVENT_ID, "key", AuditSourceService.CLIENT_MANAGEMENT, "SG", "correlation", "actor",
                null, CLIENT_ID, null, "CLIENT_VERIFICATION_LINK_SENT", AuditOutcome.SUCCEEDED, null, OCCURRED_AT,
                new CanonicalAuditPayload.Encrypted("key-1", new byte[] {1}));

        assertThat(event.action()).isEqualTo("CLIENT_VERIFICATION_LINK_SENT");
        assertThatIllegalArgumentException().isThrownBy(() -> CanonicalAuditEvent.create(
                EVENT_ID, "key", AuditSourceService.CLIENT_MANAGEMENT, "SG", "correlation", "actor",
                null, null, null, "CLIENT_VERIFICATION_LINK_SENT", AuditOutcome.SUCCEEDED, null, OCCURRED_AT,
                new CanonicalAuditPayload.Encrypted("key-1", new byte[] {1})));
    }

    @Test
    void clientReminderChangesAreClientEventsWithEncryptedPayloads() {
        for (String action : new String[] {"CLIENT_REMINDER_COMPLETED", "CLIENT_REMINDER_SNOOZED", "CLIENT_REMINDER_REOPENED"}) {
            CanonicalAuditEvent event = CanonicalAuditEvent.create(
                    EVENT_ID, "key", AuditSourceService.CLIENT_MANAGEMENT, "SG", "correlation", "actor",
                    null, CLIENT_ID, null, action, AuditOutcome.SUCCEEDED, null, OCCURRED_AT,
                    new CanonicalAuditPayload.Encrypted("key-1", new byte[] {1}));

            assertThat(event.action()).isEqualTo(action);
        }
        assertThatIllegalArgumentException().isThrownBy(() -> CanonicalAuditEvent.create(
                EVENT_ID, "key", AuditSourceService.CLIENT_MANAGEMENT, "SG", "correlation", "actor",
                null, null, null, "CLIENT_REMINDER_COMPLETED", AuditOutcome.SUCCEEDED, null, OCCURRED_AT,
                new CanonicalAuditPayload.Encrypted("key-1", new byte[] {1})));
    }

    @Test
    void anErasureIsAClientEventThatNamesTheClient() {
        CanonicalAuditEvent event = CanonicalAuditEvent.create(
                EVENT_ID, "key", AuditSourceService.CLIENT_MANAGEMENT, "SG", "correlation", "admin",
                null, CLIENT_ID, null, "CLIENT_ERASED", AuditOutcome.SUCCEEDED, null, OCCURRED_AT,
                new CanonicalAuditPayload.None());

        assertThat(event.action()).isEqualTo("CLIENT_ERASED");
        assertThatIllegalArgumentException().isThrownBy(() -> CanonicalAuditEvent.create(
                EVENT_ID, "key", AuditSourceService.CLIENT_MANAGEMENT, "SG", "correlation", "admin",
                null, null, null, "CLIENT_ERASED", AuditOutcome.SUCCEEDED, null, OCCURRED_AT,
                new CanonicalAuditPayload.None()));
    }

    @Test
    void theCaseServicesErasureIsACaseEventWithTheClientOnly() {
        CanonicalAuditEvent event = CanonicalAuditEvent.create(
                EVENT_ID, "client-erasure:" + CLIENT_ID, AuditSourceService.CLIENT_REQUEST_CASE_MANAGEMENT, "SG",
                "correlation", "system", null, CLIENT_ID, null, "CASE_CLIENT_DATA_ERASED", AuditOutcome.SUCCEEDED,
                null, OCCURRED_AT, new CanonicalAuditPayload.None());

        assertThat(event.action()).isEqualTo("CASE_CLIENT_DATA_ERASED");
    }

    @Test
    void arbitraryReasonTextIsRejected() {
        assertThatIllegalArgumentException().isThrownBy(() -> CanonicalAuditEvent.create(
                EVENT_ID, "key", AuditSourceService.CLIENT_MANAGEMENT, "SG", "correlation", "actor",
                null, null, null, "CLIENT_AUTHORIZATION_CHECKED", AuditOutcome.DENIED,
                "session expired because user@example.test", OCCURRED_AT, CanonicalAuditPayload.none()));
    }

    @Test
    void clientManagementOwnsTransactionReadEventsWithTransactionIdentifiers() {
        CanonicalAuditEvent detail = CanonicalAuditEvent.create(
                EVENT_ID, "key", AuditSourceService.CLIENT_MANAGEMENT, "SG", "correlation", "actor",
                null, CLIENT_ID, ACCOUNT_ID, TRANSACTION_ID, "TRANSACTION_READ", AuditOutcome.SUCCEEDED,
                null, OCCURRED_AT, CanonicalAuditPayload.none());
        CanonicalAuditEvent unresolved = CanonicalAuditEvent.create(
                EVENT_ID, "key", AuditSourceService.CLIENT_MANAGEMENT, "SG", "correlation", "actor",
                null, null, null, TRANSACTION_ID, "TRANSACTION_READ", AuditOutcome.DENIED,
                "RESOURCE_UNAVAILABLE", OCCURRED_AT, CanonicalAuditPayload.none());

        assertThat(detail.transactionId()).isEqualTo(TRANSACTION_ID);
        assertThat(unresolved.transactionId()).isEqualTo(TRANSACTION_ID);
        assertThat(unresolved.clientId()).isNull();
    }

    @Test
    void transactionReadWithoutAnyIdentifierIsRejected() {
        assertThatIllegalArgumentException().isThrownBy(() -> CanonicalAuditEvent.create(
                EVENT_ID, "key", AuditSourceService.CLIENT_MANAGEMENT, "SG", "correlation", "actor",
                null, null, null, null, "TRANSACTION_READ", AuditOutcome.SUCCEEDED, null, OCCURRED_AT,
                CanonicalAuditPayload.none()));
    }

    @Test
    void userManagementEventsRejectTransactionIdentifiers() {
        assertThatIllegalArgumentException().isThrownBy(() -> CanonicalAuditEvent.create(
                EVENT_ID, "key", AuditSourceService.USER_MANAGEMENT, "SG", "correlation", "actor",
                null, null, null, TRANSACTION_ID, "USER_ENABLED", AuditOutcome.SUCCEEDED, null, OCCURRED_AT,
                new CanonicalAuditPayload.Sanitized("{}")));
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
