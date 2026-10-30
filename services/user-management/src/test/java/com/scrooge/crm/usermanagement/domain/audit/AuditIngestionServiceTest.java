package com.scrooge.crm.usermanagement.domain.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.domain.bootstrap.CallingService;
import com.scrooge.crm.usermanagement.infrastructure.config.SharedAuditOwnerProperties;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class AuditIngestionServiceTest {

    private static final UUID EVENT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID CLIENT_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID ACCOUNT_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private final AtomicReference<CanonicalAuditEvent> stored = new AtomicReference<>();
    private AuditDeliveryOutcome nextOutcome = AuditDeliveryOutcome.ACCEPTED;
    private final AuditIngestionService service = new AuditIngestionService(event -> {
        stored.set(event);
        return nextOutcome;
    }, new SharedAuditOwnerProperties("SG", 4));

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"OUTREACH_ATTEMPT_LOGGED", "CONTACT_RULE_OVERRIDDEN",
        "ENGAGEMENT_STATE_CHANGED", "CLIENT_OUTREACH_CLOSED", "CLIENT_OUTREACH_REOPENED",
        "CAMPAIGN_CREATED", "CAMPAIGN_UPDATED", "CAMPAIGN_STATUS_CHANGED", "OUTREACH_WORKFLOW_CHANGED", "OUTREACH_WORKFLOW_RUN_CHANGED"})
    void outreachActionsRequireTheirOwnSourceEncryptedPayloadAndCorrectResource(String action) {
        UUID client = (action.startsWith("CAMPAIGN_") || action.equals("OUTREACH_WORKFLOW_CHANGED")) ? null : CLIENT_ID;
        var request = new AuditIngestionCommand(1, EVENT_ID, "key", "SG", "corr", "actor", null,
                client, null, null, action, AuditOutcome.SUCCEEDED, null,
                Instant.parse("2026-09-21T00:00:00Z"), "key-1", new byte[]{1, 2, 3, 4});
        service.ingest(CallingService.OUTREACH_SERVICE, request);
        assertThat(stored.get().sourceService()).isEqualTo(AuditSourceService.ENGAGEMENT_OUTREACH);
        assertThatIllegalArgumentException().isThrownBy(() -> service.ingest(CallingService.CLIENT_SERVICE, request));
        var wrongResource = new AuditIngestionCommand(1, EVENT_ID, "key", "SG", "corr", "actor", null,
                client == null ? CLIENT_ID : null, null, null, action, AuditOutcome.SUCCEEDED, null,
                request.occurredAt(), "key-1", new byte[]{1});
        assertThatIllegalArgumentException().isThrownBy(() -> service.ingest(CallingService.OUTREACH_SERVICE, wrongResource));
    }

    @Test
    void outreachCannotSubmitAnotherSourcesActionsOrWrongEntity() {
        assertThatIllegalArgumentException().isThrownBy(() -> service.ingest(CallingService.OUTREACH_SERVICE, accountRequest("SG")));
        assertThatThrownBy(() -> service.ingest(CallingService.OUTREACH_SERVICE, accountRequest("OTHER")))
                .isInstanceOf(ProblemException.class).hasFieldOrPropertyWithValue("problem", Problem.FORBIDDEN);
    }

    @Test
    void sourceComesFromMachineIdentityAndAccountPayloadIsAbsent() {
        AuditDeliveryOutcome outcome = service.ingest(CallingService.ACCOUNT_SERVICE, accountRequest("SG"));

        assertThat(outcome).isEqualTo(AuditDeliveryOutcome.ACCEPTED);
        assertThat(stored.get().sourceService()).isEqualTo(AuditSourceService.ACCOUNT_MANAGEMENT);
        assertThat(stored.get().payload()).isInstanceOf(CanonicalAuditPayload.None.class);
    }

    @Test
    void clientManagementMachineIdentityOwnsConsolidatedAccountEvents() {
        service.ingest(CallingService.CLIENT_SERVICE, accountRequest("SG"));

        assertThat(stored.get().sourceService()).isEqualTo(AuditSourceService.CLIENT_MANAGEMENT);
        assertThat(stored.get().accountId()).isEqualTo(ACCOUNT_ID);
    }

    @Test
    void preservesDecodedClientCiphertextExactly() {
        byte[] ciphertext = {1, 2, 3, 4};
        AuditIngestionCommand request = new AuditIngestionCommand(1, EVENT_ID, "key", "SG", "corr", "actor",
                null, CLIENT_ID, null, null, "CLIENT_UPDATED", AuditOutcome.SUCCEEDED, null,
                Instant.parse("2026-09-21T00:00:00Z"), "kms-key", ciphertext);

        service.ingest(CallingService.CLIENT_SERVICE, request);

        assertThat(((CanonicalAuditPayload.Encrypted) stored.get().payload()).ciphertext())
                .containsExactly(ciphertext);
    }

    @Test
    void acceptsSanitizedImportLifecycleEvidence() {
        AuditIngestionCommand request = new AuditIngestionCommand(1, EVENT_ID, "import-run:started", "SG",
                "corr", "SYSTEM", null, null, null, null, "TRANSACTION_IMPORT_STARTED",
                AuditOutcome.SUCCEEDED, null, Instant.parse("2026-10-11T00:00:00Z"), null, null,
                "{\"startedAt\":\"2026-10-11T00:00:00Z\"}");

        service.ingest(CallingService.CLIENT_SERVICE, request);

        assertThat(stored.get().payload()).isInstanceOfSatisfying(CanonicalAuditPayload.Sanitized.class,
                payload -> assertThat(payload.json()).contains("startedAt"));
    }

    @Test
    void rejectsWrongLegalEntityOversizedCiphertextAndTransactionCaller() {
        assertThatThrownBy(() -> service.ingest(CallingService.ACCOUNT_SERVICE, accountRequest("OTHER")))
                .isInstanceOf(ProblemException.class).hasFieldOrPropertyWithValue("problem", Problem.FORBIDDEN);
        AuditIngestionCommand oversized = clientRequest(new byte[5]);
        assertThatIllegalArgumentException().isThrownBy(
                () -> service.ingest(CallingService.CLIENT_SERVICE, oversized));
        assertThatThrownBy(() -> service.ingest(CallingService.TRANSACTION_SERVICE, accountRequest("SG")))
                .isInstanceOf(ProblemException.class).hasFieldOrPropertyWithValue("problem", Problem.FORBIDDEN);
    }

    @Test
    void mapsConflictAndUnavailableWithoutLosingReplaySuccess() {
        nextOutcome = AuditDeliveryOutcome.ALREADY_PRESENT;
        assertThat(service.ingest(CallingService.ACCOUNT_SERVICE, accountRequest("SG")))
                .isEqualTo(AuditDeliveryOutcome.ALREADY_PRESENT);

        nextOutcome = AuditDeliveryOutcome.CONFLICTED;
        assertThatThrownBy(() -> service.ingest(CallingService.ACCOUNT_SERVICE, accountRequest("SG")))
                .isInstanceOf(ProblemException.class).hasFieldOrPropertyWithValue("problem", Problem.AUDIT_EVENT_CONFLICT);

        nextOutcome = AuditDeliveryOutcome.UNAVAILABLE;
        assertThatThrownBy(() -> service.ingest(CallingService.ACCOUNT_SERVICE, accountRequest("SG")))
                .isInstanceOf(ProblemException.class).hasFieldOrPropertyWithValue("problem", Problem.AUDIT_INGESTION_UNAVAILABLE);
    }

    private AuditIngestionCommand accountRequest(String legalEntity) {
        return new AuditIngestionCommand(1, EVENT_ID, "key", legalEntity, "corr", "actor", null, CLIENT_ID,
                ACCOUNT_ID, null, "ACCOUNT_CREATED", AuditOutcome.SUCCEEDED, null,
                Instant.parse("2026-09-21T00:00:00Z"), null, null);
    }

    private AuditIngestionCommand clientRequest(byte[] ciphertext) {
        return new AuditIngestionCommand(1, EVENT_ID, "key", "SG", "corr", "actor", null, CLIENT_ID,
                null, null, "CLIENT_UPDATED", AuditOutcome.SUCCEEDED, null,
                Instant.parse("2026-09-21T00:00:00Z"), "kms-key", ciphertext);
    }
}
