package com.scrooge.crm.clientmanagement.integration;

import com.scrooge.crm.clientmanagement.support.TestClients;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doReturn;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import com.scrooge.crm.clientmanagement.api.CorrelationIdFilter;
import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDecision;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientLifecycle;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.security.CurrentUserAuthorizationPort;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.domain.security.UserAccountStatus;
import com.scrooge.crm.clientmanagement.domain.security.UserRole;
import com.scrooge.crm.clientmanagement.domain.client.VerificationStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.scrooge.crm.clientmanagement.domain.audit.AuditOutboxPort;
import com.scrooge.crm.clientmanagement.domain.notification.NotificationOutboxPort;
import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
class ClientVerificationIT {
    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";
    private static final UUID AGENT_USER_ID = UUID.fromString("8d6648bb-8a15-4b44-9a82-ca5f8d34beb1");
    private static final UUID OTHER_AGENT_USER_ID = UUID.fromString("9e7759cc-9b26-5c55-ab93-db6e9e45cfc2");

    @MockitoBean CurrentUserAuthorizationPort authorizationPort;
    @MockitoSpyBean java.time.Clock clock;
    @MockitoSpyBean AuditOutboxPort audits;
    @MockitoSpyBean NotificationOutboxPort notifications;
    @Autowired MockMvcTester mvc;
    @Autowired ClientRepository clients;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void prepareDisposableDatabase() {
        // Testcontainers owns this database. TRUNCATE avoids append-only row mutation triggers.
        jdbc.execute("TRUNCATE verification_review, verification_evidence_reference, synthetic_identity_evidence, "
            + "audit_outbox, email_outbox, authorization_audit_outbox, audit_event, email_recipient, "
            + "email_event, authorization_audit_event, client CASCADE");
        doReturn(Instant.parse("2026-10-15T02:00:00.123456789Z")).when(clock).instant();
        authorize(AGENT_USER_ID, UserRole.AGENT, UserAccountStatus.ACTIVE);
    }

    private void authorize(UUID userId, UserRole role, UserAccountStatus status) {
        when(authorizationPort.check(any())).thenReturn(new AuthorizationDecision(
            true, userId, role, status, null, Instant.parse("2026-09-18T06:00:00Z")));
    }

    private UUID create() {
        UUID id = UUID.randomUUID();
        persistClient(id, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.INACTIVE, VerificationStatus.UNVERIFIED);
        return id;
    }

    private String path(UUID id) { return "/api/v1/clients/" + id + "/verification-reviews"; }

    private String passing(long version, String reference) {
        return """
            {"profileVersion":%d,"reviewMethod":"IN_PERSON","evidenceReference":"%s",
             "result":"PASSED","reasonCode":"MANUAL_REVIEW_PASSED","identityEvidenceReviewed":true,
             "nameMatches":true,"dateOfBirthMatches":true,"attested":true}
            """.formatted(version, reference);
    }

    private String failing(long version, String reference) {
        return passing(version, reference).replace("PASSED", "FAILED")
            .replace("MANUAL_REVIEW_FAILED", "IDENTITY_MISMATCH").replace("\"nameMatches\":true", "\"nameMatches\":false");
    }

    private org.springframework.test.web.servlet.assertj.MvcTestResult submit(UUID id, UUID key, String body) {
        return mvc.post().uri(path(id)).header("Idempotency-Key", key.toString())
            .header(CorrelationIdFilter.HEADER, "review-integration-test")
            .contentType(MediaType.APPLICATION_JSON).content(body)
            .with(agentAuth("agent-123", "client-management/clients.write")).exchange();
    }

    @Test
    void passingReviewApprovesAndPersistsReceiptAuditAndNotificationAtomically() {
        UUID id = create();
        var result = submit(id, UUID.randomUUID(), passing(0, "CHECK-001"));
        assertThat(result).hasStatus(HttpStatus.CREATED);
        assertThat(result).bodyJson().extractingPath("$.approvedAtSubmission").isEqualTo(true);
        assertThat(result).bodyJson().extractingPath("$.reviewedBy").asString().isEqualTo(AGENT_USER_ID.toString());
        assertThat(result).bodyJson().extractingPath("$.profileVersion").isEqualTo(0);
        Client client = clients.findByClientId(id).orElseThrow();
        assertThat(client.verificationStatus()).isEqualTo(VerificationStatus.APPROVED);
        assertThat(client.lifecycle()).isEqualTo(ClientLifecycle.ACTIVE);
        assertThat(client.verifiedBy()).isEqualTo(AGENT_USER_ID.toString());
        assertThat(client.verifiedProfileVersion()).isZero();
        assertThat(client.recordVersion()).isEqualTo(1);
        assertThat(count("verification_review")).isEqualTo(1);
        assertThat(count("verification_evidence_reference")).isEqualTo(1);
        assertThat(count("audit_event")).isEqualTo(1);
        assertThat(count("audit_outbox")).isEqualTo(1);
        assertThat(count("email_event")).isEqualTo(1);
        assertThat(count("email_outbox")).isEqualTo(1);
        var profile = mvc.get().uri("/api/v1/clients/" + id)
            .with(agentAuth("agent-123", "client-management/clients.read")).exchange();
        assertThat(profile).bodyJson().extractingPath("$.verifiedProfileVersion").isEqualTo(0);
    }

    @Test
    void failedReviewIsRecordedWithoutApprovalOrEmailAndCanBeCorrected() {
        UUID id = create();
        assertThat(submit(id, UUID.randomUUID(), failing(0, "CHECK-002"))).hasStatus(HttpStatus.CREATED);
        assertThat(clients.findByClientId(id).orElseThrow().verificationStatus()).isEqualTo(VerificationStatus.UNVERIFIED);
        assertThat(count("email_event")).isZero();
        assertThat(jdbc.queryForObject("SELECT outcome FROM audit_event", String.class)).isEqualTo("FAILED");
        assertThat(submit(id, UUID.randomUUID(), passing(0, "CHECK-002"))).hasStatus(HttpStatus.CREATED);
        assertThat(count("verification_review")).isEqualTo(2);
        assertThat(count("verification_evidence_reference")).isEqualTo(1);
    }

    @Test
    void exactRetryReturnsSameReceiptEvenAfterProfileEditWithoutRestoringApproval() throws Exception {
        UUID id = create(); UUID key = UUID.randomUUID(); String body = passing(0, "CHECK-003");
        var first = submit(id, key, body);
        assertThat(first).hasStatus(HttpStatus.CREATED);
        // Use the same domain update path as the profile service; every update invalidates approval.
        Client client = clients.findByClientId(id).orElseThrow();
        client.applyProfileUpdate(client.profile(), Instant.now());
        clients.saveAndFlush(client);
        var retry = submit(id, key, body);
        assertThat(retry).hasStatus(HttpStatus.OK);
        assertThat(retry.getResponse().getContentAsString()).isEqualTo(first.getResponse().getContentAsString());
        assertThat(clients.findByClientId(id).orElseThrow().verificationStatus()).isEqualTo(VerificationStatus.UNVERIFIED);
        assertThat(count("verification_review")).isEqualTo(1);
        assertThat(count("audit_event")).isEqualTo(1);
        assertThat(count("email_event")).isEqualTo(1);
        assertThat(submit(id, UUID.randomUUID(), passing(client.recordVersion(), "CHECK-003")))
            .hasStatus(HttpStatus.CONFLICT);
    }

    @Test
    void changedPayloadAndCrossClientKeyReuseConflictWithoutWriting() {
        UUID id = create(); UUID key = UUID.randomUUID();
        assertThat(submit(id, key, failing(0, "CHECK-004"))).hasStatus(HttpStatus.CREATED);
        assertThat(submit(id, key, passing(0, "CHECK-004"))).hasStatus(HttpStatus.CONFLICT);
        UUID other = UUID.randomUUID();
        persistClient(other, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.INACTIVE, VerificationStatus.UNVERIFIED);
        assertThat(submit(other, key, passing(0, "CHECK-OTHER"))).hasStatus(HttpStatus.CONFLICT);
        assertThat(submit(other, UUID.randomUUID(), passing(0, "CHECK-004"))).hasStatus(HttpStatus.CONFLICT);
        assertThat(count("verification_review")).isEqualTo(1);
    }

    @Test
    void staleVersionMissingAttestationAndInconsistentFindingsCannotApprove() {
        UUID id = create();
        var stale = submit(id, UUID.randomUUID(), passing(9, "STALE"));
        assertThat(stale).hasStatus(HttpStatus.CONFLICT);
        assertThat(stale).bodyJson().extractingPath("$.code").asString().isEqualTo("stale-version");
        for (String body : new String[] {
            passing(0,"CHECK").replace("\"attested\":true", "\"attested\":false"),
            passing(0,"CHECK").replace("\"nameMatches\":true", "\"nameMatches\":false"),
            passing(0,"CHECK").replace("\"profileVersion\":0,", ""),
            passing(0,"CHECK").replace("CHECK", "https://private.example/record"),
            passing(0,"CHECK").replace("\"nameMatches\":true,", "")
        }) assertThat(submit(id, UUID.randomUUID(), body)).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(count("verification_review")).isZero();
        assertThat(count("audit_event")).isZero();
    }

    @Test
    void historyIsPagedNewestFirstAndRequiresReadScopeAndOwnership() {
        UUID id = create();
        assertThat(submit(id, UUID.randomUUID(), failing(0,"HISTORY-1"))).hasStatus(HttpStatus.CREATED);
        assertThat(submit(id, UUID.randomUUID(), failing(0,"HISTORY-2"))).hasStatus(HttpStatus.CREATED);
        var history = mvc.get().uri(path(id) + "?page=0&size=1")
            .with(agentAuth("agent-123", "client-management/clients.read")).exchange();
        assertThat(history).hasStatus(HttpStatus.OK);
        assertThat(history).bodyJson().extractingPath("$.items[0].evidenceReference").asString().isEqualTo("HISTORY-2");
        assertThat(history).bodyJson().extractingPath("$.page.totalElements").isEqualTo(2);
        assertThat(mvc.get().uri(path(id)).with(agentAuth("agent-123", "client-management/clients.write")).exchange())
            .hasStatus(HttpStatus.FORBIDDEN);
        authorize(OTHER_AGENT_USER_ID, UserRole.AGENT, UserAccountStatus.ACTIVE);
        assertThat(mvc.get().uri(path(id)).with(agentAuth("agent-other", "client-management/clients.read")).exchange())
            .hasStatus(HttpStatus.NOT_FOUND);
        assertThat(submit(id, UUID.randomUUID(), passing(0,"UNOWNED"))).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void replaysReauthorizeAndCannotLeakReceiptsToDisabledOrAdministrativeUsers() {
        UUID id=create(); UUID key=UUID.randomUUID(); String body=passing(0,"AUTH-1");
        assertThat(submit(id,key,body)).hasStatus(HttpStatus.CREATED);
        authorize(AGENT_USER_ID, UserRole.ADMIN, UserAccountStatus.ACTIVE);
        assertThat(submit(id,key,body)).hasStatus(HttpStatus.FORBIDDEN);
        authorize(AGENT_USER_ID, UserRole.AGENT, UserAccountStatus.DISABLED);
        assertThat(submit(id,key,body)).hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    void crossEntityDeletedAndMissingClientsAreIndistinguishable() {
        UUID id=UUID.randomUUID();
        persistClient(id,AGENT_USER_ID.toString(),"OTHER-ENTITY",ClientLifecycle.INACTIVE,VerificationStatus.UNVERIFIED);
        assertThat(submit(id,UUID.randomUUID(),passing(0,"ENTITY"))).hasStatus(HttpStatus.NOT_FOUND);
        jdbc.update("UPDATE client SET lifecycle='DELETED', deleted_at=NOW() WHERE client_id=?",id);
        assertThat(submit(id,UUID.randomUUID(),passing(0,"ENTITY"))).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(submit(UUID.randomUUID(),UUID.randomUUID(),passing(0,"MISSING"))).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void auditFailureRollsBackReferenceReviewApprovalAndNotification() {
        UUID id=create();
        doThrow(new DependencyUnavailableException("audit")).when(audits).append(any());
        assertThat(submit(id,UUID.randomUUID(),passing(0,"ROLLBACK-AUDIT"))).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
        assertRolledBack(id);
    }

    @Test
    void notificationIntentFailureRollsBackReviewApprovalAndAudit() {
        UUID id=create();
        doThrow(new DependencyUnavailableException("notification")).when(notifications).append(any());
        assertThat(submit(id,UUID.randomUUID(),passing(0,"ROLLBACK-EMAIL"))).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
        assertRolledBack(id);
    }

    private void assertRolledBack(UUID id) {
        assertThat(count("verification_review")).isZero();
        assertThat(count("verification_evidence_reference")).isZero();
        assertThat(count("audit_event")).isZero();
        assertThat(count("email_event")).isZero();
        assertThat(clients.findByClientId(id).orElseThrow().verificationStatus()).isEqualTo(VerificationStatus.UNVERIFIED);
    }

    @Test
    void concurrentExactRetriesProduceOneReviewAndOneApproval() throws Exception {
        UUID id=create(); UUID key=UUID.randomUUID(); String body=passing(0,"CONCURRENT");
        var start=new CountDownLatch(1);
        try (var pool=Executors.newFixedThreadPool(2)) {
            var a=pool.submit(() -> { start.await(); return submit(id,key,body); });
            var b=pool.submit(() -> { start.await(); return submit(id,key,body); });
            start.countDown();
            assertThat(Set.of(a.get(20,TimeUnit.SECONDS).getResponse().getStatus(),
                b.get(20,TimeUnit.SECONDS).getResponse().getStatus())).containsExactlyInAnyOrder(200,201);
        }
        assertThat(count("verification_review")).isEqualTo(1);
        assertThat(count("audit_event")).isEqualTo(1);
        assertThat(count("email_event")).isEqualTo(1);
    }

    @Test
    void verifyOnlySendsTheUploadLinkAndLegacyEvidenceStillCannotApprove() {
        UUID id=create();
        jdbc.update("INSERT INTO synthetic_identity_evidence "
            + "(evidence_id,legal_entity_id,client_id,profile_version,outcome,reason_code,actor_id,checked_at) "
            + "VALUES (?,?,?,0,'MATCHED','PROFILE_MATCH',?,NOW())", UUID.randomUUID(),LEGAL_ENTITY_ID,id,AGENT_USER_ID.toString());
        assertThat(mvc.post().uri("/api/v1/clients/"+id+"/verify")
            .with(agentAuth("agent-123","client-management/clients.write")).exchange()).hasStatusOk();
        assertThat(clients.findByClientId(id).orElseThrow().verificationStatus())
            .isEqualTo(VerificationStatus.PENDING_SUBMISSION);
        assertThat(count("verification_review")).isZero();
    }

    @Test
    void storedHistoryCannotBeUpdatedOrDeletedAndLegacyRowsCannotApprove() {
        UUID id=create();
        jdbc.update("INSERT INTO synthetic_identity_evidence "
            + "(evidence_id,legal_entity_id,client_id,profile_version,outcome,reason_code,actor_id,checked_at) "
            + "VALUES (?,?,?,0,'MATCHED','PROFILE_MATCH',?,NOW())", UUID.randomUUID(),LEGAL_ENTITY_ID,id,AGENT_USER_ID.toString());
        for (String suffix: new String[]{"/verification-evidence"}) {
            assertThat(mvc.post().uri("/api/v1/clients/"+id+suffix)
                .with(agentAuth("agent-123","client-management/clients.write")).exchange()).hasStatus(HttpStatus.NOT_FOUND);
        }
        assertThat(count("synthetic_identity_evidence")).isEqualTo(1);
        assertThat(clients.findByClientId(id).orElseThrow().verificationStatus()).isEqualTo(VerificationStatus.UNVERIFIED);
        assertThat(submit(id,UUID.randomUUID(),failing(0,"IMMUTABLE"))).hasStatus(HttpStatus.CREATED);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM verification_review")).hasMessageContaining("immutable");
        assertThatThrownBy(() -> jdbc.update("UPDATE verification_evidence_reference SET profile_version=1"))
            .hasMessageContaining("immutable");
    }

    @Test
    void requiredHeadersAndPublicAuthenticationAreEnforced() {
        UUID id = create();
        var missing = mvc.post().uri(path(id)).contentType(MediaType.APPLICATION_JSON).content(passing(0,"HEADERS"))
            .with(agentAuth("agent-123","client-management/clients.write")).exchange();
        assertThat(missing).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(mvc.post().uri(path(id)).header("Idempotency-Key", "not-a-uuid")
            .contentType(MediaType.APPLICATION_JSON).content(passing(0,"HEADERS"))
            .with(agentAuth("agent-123","client-management/clients.write")).exchange()).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(mvc.post().uri(path(id)).header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON).content(passing(0,"HEADERS")).exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(mvc.post().uri(path(id)).header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON).content(passing(0,"HEADERS"))
            .with(agentAuth("agent-123","client-management/clients.read")).exchange()).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(mvc.get().uri(path(id)).exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(count("verification_review")).isZero();
    }

    @Test
    void callerCannotChooseReviewerEntityOrTimestamp() {
        UUID id = create();
        String body = passing(0,"SERVER-OWNED").replace("{", "{\"reviewedBy\":\"forged\",\"legalEntityId\":\"OTHER\",\"reviewedAt\":\"2000-01-01T00:00:00Z\",");
        var result = submit(id,UUID.randomUUID(),body);
        assertThat(result).hasStatus(HttpStatus.CREATED);
        assertThat(result).bodyJson().extractingPath("$.reviewedBy").asString().isEqualTo(AGENT_USER_ID.toString());
        assertThat(result).bodyJson().extractingPath("$.legalEntityId").asString().isEqualTo(LEGAL_ENTITY_ID);
        assertThat(result).bodyJson().extractingPath("$.reviewedAt").asString().isEqualTo("2026-10-15T02:00:00.123456Z");
    }

    @Test
    void concurrentDifferentSubmissionsCannotApproveOneVersionTwice() throws Exception {
        UUID id=create();
        var start=new CountDownLatch(1);
        try (var pool=Executors.newFixedThreadPool(2)) {
            var a=pool.submit(() -> { start.await(); return submit(id,UUID.randomUUID(),passing(0,"RACE-A")); });
            var b=pool.submit(() -> { start.await(); return submit(id,UUID.randomUUID(),passing(0,"RACE-B")); });
            start.countDown();
            assertThat(Set.of(a.get(20,TimeUnit.SECONDS).getResponse().getStatus(),
                b.get(20,TimeUnit.SECONDS).getResponse().getStatus())).containsExactlyInAnyOrder(201,409);
        }
        assertThat(count("verification_review")).isEqualTo(1);
        assertThat(count("email_event")).isEqualTo(1);
    }

    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;

    @Test
    void reviewWaitingForAConcurrentProfileEditRejectsTheOldVersion() throws Exception {
        UUID id = create();
        try (var pool = Executors.newSingleThreadExecutor()) {
            var pending = new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.Future<org.springframework.test.web.servlet.assertj.MvcTestResult>>();
            new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                Client client = clients.findWithLockByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
                    LEGAL_ENTITY_ID, AGENT_USER_ID.toString(), id, ClientLifecycle.DELETED).orElseThrow();
                pending.set(pool.submit(() -> submit(id,UUID.randomUUID(),passing(0,"EDIT-RACE"))));
                client.applyProfileUpdate(client.profile(), Instant.now());
                clients.saveAndFlush(client);
            });
            assertThat(pending.get().get(20,TimeUnit.SECONDS)).hasStatus(HttpStatus.CONFLICT);
        }
        assertThat(count("verification_review")).isZero();
        assertThat(count("audit_event")).isZero();
        assertThat(clients.findByClientId(id).orElseThrow().verificationStatus()).isEqualTo(VerificationStatus.UNVERIFIED);
    }

    @Test
    void concurrentCrossClientKeyReuseRollsBackTheLosingReferenceAndReview() throws Exception {
        UUID first = create(); UUID second = UUID.randomUUID(); UUID key = UUID.randomUUID();
        persistClient(second, AGENT_USER_ID.toString(),LEGAL_ENTITY_ID,ClientLifecycle.INACTIVE,VerificationStatus.UNVERIFIED);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> { start.await(); return submit(first,key,passing(0,"KEY-RACE-A")); });
            var b = pool.submit(() -> { start.await(); return submit(second,key,passing(0,"KEY-RACE-B")); });
            start.countDown();
            assertThat(Set.of(a.get(20,TimeUnit.SECONDS).getResponse().getStatus(),
                b.get(20,TimeUnit.SECONDS).getResponse().getStatus())).containsExactlyInAnyOrder(201,409);
        }
        assertThat(count("verification_review")).isEqualTo(1);
        assertThat(count("verification_evidence_reference")).isEqualTo(1);
        assertThat(count("audit_event")).isEqualTo(1);
        assertThat(count("email_event")).isEqualTo(1);
    }

    private Client persistClient(UUID clientId, String owningAgentId, String legalEntityId, ClientLifecycle lifecycle, VerificationStatus status) {
        ClientProfile profile = new ClientProfile(
            new PersonName("Jane"),
            new PersonName("Tan"),
            LocalDate.of(1990, 1, 15),
            Gender.FEMALE,
            new EmailAddress("jane." + clientId + "@example.com"),
            new PhoneNumber("+65" + String.format("%08d", Math.floorMod(clientId.hashCode(), 100000000))),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983")
        );
        Instant now = Instant.parse("2026-09-18T10:00:00Z");
        Client client = TestClients.create(new ClientId(clientId), legalEntityId, owningAgentId, profile, now);
        client = clients.saveAndFlush(client);
        if (lifecycle == ClientLifecycle.DELETED) {
            jdbc.update("UPDATE client SET lifecycle = 'DELETED', deleted_at = NOW() WHERE client_id = ?", clientId);
        } else if (lifecycle == ClientLifecycle.ACTIVE && status == VerificationStatus.APPROVED) {
            jdbc.update("UPDATE client SET lifecycle = 'ACTIVE', verification_status = 'APPROVED', verified_by = ?, verified_at = NOW(), verified_profile_version = 0 WHERE client_id = ?", owningAgentId, clientId);
        }
        return clients.findById(client.recordId()).orElse(client);
    }

    private RequestPostProcessor agentAuth(String subject, String scope) {
        return authentication(UsernamePasswordAuthenticationToken.authenticated(
            new AccessTokenIdentity(
                subject,
                "jti-" + subject,
                Instant.parse("2026-09-18T06:00:00Z"),
                "test-frontend-client",
                Set.of(scope)
            ),
            null,
            Set.of(new SimpleGrantedAuthority("SCOPE_" + scope))
        ));
    }

    private long count(String table) {
        Long value = jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
        return value == null ? 0 : value;
    }

}
