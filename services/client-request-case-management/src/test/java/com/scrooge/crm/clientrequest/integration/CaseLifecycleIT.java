package com.scrooge.crm.clientrequest.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientrequest.domain.CaseAttachment;
import com.scrooge.crm.clientrequest.domain.CaseDetail;
import com.scrooge.crm.clientrequest.domain.CaseNotRepliableException;
import com.scrooge.crm.clientrequest.domain.CaseRequirement;
import com.scrooge.crm.clientrequest.domain.CaseSource;
import com.scrooge.crm.clientrequest.domain.Classification;
import com.scrooge.crm.clientrequest.domain.ClientContact;
import com.scrooge.crm.clientrequest.domain.MailMessage;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.RequirementStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import com.scrooge.crm.clientrequest.domain.CaseEventType;
import com.scrooge.crm.clientrequest.domain.CaseLockedException;
import com.scrooge.crm.clientrequest.domain.CaseNotFoundException;
import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.CaseStatus;
import com.scrooge.crm.clientrequest.domain.CaseValidationException;
import com.scrooge.crm.clientrequest.domain.CreateCaseCommand;
import com.scrooge.crm.clientrequest.domain.IllegalCaseTransitionException;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.UpdateCaseCommand;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest
@ActiveProfiles("local")
@Testcontainers(disabledWithoutDocker = true)
class CaseLifecycleIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    CaseService service;

    @Autowired
    org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Test
    void caseChangesPersistMetadataOnlyAuditIntent() {
        var created = createCase("audit-agent");
        var requestCase = created.view().requestCase();
        service.flag(requestCase.caseNumber(), "audit-agent");
        var rows = jdbc.queryForList("select action, actor_id, status from client_request.audit_outbox where case_id = ? order by action",
                requestCase.id());
        assertThat(rows).hasSize(2);
        assertThat(rows).extracting(row -> row.get("action")).containsExactly("CASE_CREATED", "CASE_FLAGGED");
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.get("actor_id")).isEqualTo("audit-agent");
            assertThat(row.get("status")).isEqualTo("PENDING");
        });
    }

    private CaseDetail createCase(String agent) {
        return service.create(new CreateCaseCommand(RequestCategory.PERSONAL_DETAILS_CHANGE, "Tan Wei Ming", "CLI-1001", "Moved"), agent);
    }

    @Autowired
    com.scrooge.crm.clientrequest.domain.StaffReadScope originalStaffScope;

    @Test
    void administratorReadsAcrossAgentsOnlyForClientsVisibleInTheCurrentEntity() {
        String visibleClient = java.util.UUID.randomUUID().toString();
        String unavailableClient = java.util.UUID.randomUUID().toString();
        var visible = service.create(new CreateCaseCommand(RequestCategory.GENERAL_ENQUIRY, "Visible Client", visibleClient, "Read only"), "other-agent");
        var hidden = service.create(new CreateCaseCommand(RequestCategory.GENERAL_ENQUIRY, "Hidden Client", unavailableClient, "Hidden"), "other-agent");
        var scope = org.mockito.Mockito.mock(com.scrooge.crm.clientrequest.domain.StaffReadScope.class);
        org.mockito.Mockito.when(scope.isAdministrator()).thenReturn(true);
        org.mockito.Mockito.when(scope.clientIds()).thenReturn(java.util.Set.of(visibleClient));
        org.mockito.Mockito.when(scope.canReadClient(visibleClient)).thenReturn(true);
        service.configureStaffReads(scope);
        try {
            var list = service.list("admin", null, null, false, 0, 20);
            assertThat(list.getTotalElements()).isEqualTo(1);
            assertThat(list.getContent().getFirst().requestCase().clientRef()).isEqualTo(visibleClient);
            String number = visible.view().requestCase().caseNumber();
            assertThat(service.get(number, "admin").view().requestCase().status()).isEqualTo(CaseStatus.NEW);
            assertThatThrownBy(() -> service.get(hidden.view().requestCase().caseNumber(), "admin"))
                .isInstanceOf(com.scrooge.crm.clientrequest.domain.CaseNotFoundException.class);
        } finally { service.configureStaffReads(originalStaffScope); }
    }

    @Test
    void casesRecordTheAgentsUserIdAndOlderCasesAreLinkedOnce() {
        java.util.UUID user = java.util.UUID.randomUUID();
        var older = createCase("link-agent").view().requestCase();
        var someoneElses = createCase("link-other").view().requestCase();
        assertThat(older.assignedUserId()).isNull();
        var scope = org.mockito.Mockito.mock(com.scrooge.crm.clientrequest.domain.StaffReadScope.class);
        org.mockito.Mockito.when(scope.userId()).thenReturn(java.util.Optional.of(user));
        service.configureStaffReads(scope);
        try {
            assertThat(createCase("link-agent").view().requestCase().assignedUserId()).isEqualTo(user);
            service.linkAssignedUser("link-agent");
            assertThat(assignedUser(older.id())).isEqualTo(user);
            assertThat(assignedUser(someoneElses.id())).isNull();
            assertThat(jdbc.queryForObject("select version from client_request.request_case where id = ?", Long.class, older.id()))
                .as("linking does not make an agent's open edit stale").isEqualTo(older.version());

            jdbc.update("update client_request.request_case set assigned_user_id = null where id = ?", older.id());
            service.linkAssignedUser("link-agent");
            assertThat(assignedUser(older.id())).as("once per agent per process").isNull();
        } finally { service.configureStaffReads(originalStaffScope); }
    }

    @Test
    void anAdministratorsReadsLinkNothing() {
        var scope = org.mockito.Mockito.mock(com.scrooge.crm.clientrequest.domain.StaffReadScope.class);
        org.mockito.Mockito.when(scope.isAdministrator()).thenReturn(true);
        org.mockito.Mockito.when(scope.userId()).thenReturn(java.util.Optional.of(java.util.UUID.randomUUID()));
        var older = createCase("admin-link").view().requestCase();
        service.configureStaffReads(scope);
        try {
            service.linkAssignedUser("admin-link");
        } finally { service.configureStaffReads(originalStaffScope); }
        assertThat(assignedUser(older.id())).isNull();
    }

    @Test
    void aLinkedCaseBelongsToItsUserIdAndAnUnlinkedOneToItsSubject() {
        java.util.UUID user = java.util.UUID.randomUUID();
        String client = java.util.UUID.randomUUID().toString();
        var unlinked = service.create(new CreateCaseCommand(RequestCategory.GENERAL_ENQUIRY, "Priya Nair", client, "Old"), "owner-sub")
            .view().requestCase();
        var scope = org.mockito.Mockito.mock(com.scrooge.crm.clientrequest.domain.StaffReadScope.class);
        org.mockito.Mockito.when(scope.userId()).thenReturn(java.util.Optional.of(user));
        service.configureStaffReads(scope);
        try {
            var linked = service.create(new CreateCaseCommand(RequestCategory.GENERAL_ENQUIRY, "Priya Nair", client, "New"), "owner-sub")
                .view().requestCase();
            String number = linked.caseNumber();
            // The same person under another Cognito subject (say, after their sign-in was recreated) keeps the linked case.
            assertThat(service.get(number, "new-sub").view().requestCase().caseNumber()).isEqualTo(number);
            assertThat(service.list("new-sub", null, null, false, 0, 100).getContent())
                .extracting(v -> v.requestCase().caseNumber()).contains(number).doesNotContain(unlinked.caseNumber());
            // The unlinked case still answers to its subject.
            assertThat(service.otherCasesForClient(number, "owner-sub")).extracting(c -> c.caseNumber()).containsExactly(unlinked.caseNumber());

            org.mockito.Mockito.when(scope.userId()).thenReturn(java.util.Optional.of(java.util.UUID.randomUUID()));
            assertThatThrownBy(() -> service.get(number, "owner-sub"))
                .as("a subject alone does not reach a case linked to someone else")
                .isInstanceOf(com.scrooge.crm.clientrequest.domain.CaseNotFoundException.class);
        } finally { service.configureStaffReads(originalStaffScope); }
    }

    private java.util.UUID assignedUser(java.util.UUID caseId) {
        return jdbc.queryForObject("select assigned_user_id from client_request.request_case where id = ?", java.util.UUID.class, caseId);
    }

    @Test
    void anAgentSeesOnlyTheirOwnOtherCasesForTheSameClient() {
        String client = java.util.UUID.randomUUID().toString();
        var first = service.create(new CreateCaseCommand(RequestCategory.GENERAL_ENQUIRY, "Priya Nair", client, "Hours"), "agent-1");
        var second = service.create(new CreateCaseCommand(RequestCategory.TRANSACTION_DISPUTE, "Priya Nair", client, "Charge"), "agent-1");
        service.create(new CreateCaseCommand(RequestCategory.GENERAL_ENQUIRY, "Priya Nair", client, "Other agent"), "agent-2");
        service.create(new CreateCaseCommand(RequestCategory.GENERAL_ENQUIRY, "Someone Else", java.util.UUID.randomUUID().toString(), "x"), "agent-1");

        var others = service.otherCasesForClient(second.view().requestCase().caseNumber(), "agent-1");

        assertThat(others).extracting(c -> c.caseNumber()).containsExactly(first.view().requestCase().caseNumber());
    }

    @Test
    void agentCanTakeACaseThroughTheWholeCycle() {
        CaseDetail created = createCase("agent-1");
        String number = created.view().requestCase().caseNumber();
        assertThat(number).matches("CASE-\\d{4}-\\d+");
        assertThat(created.view().requestCase().status()).isEqualTo(CaseStatus.NEW);

        service.flag(number, "agent-1");
        service.changeStatus(number, "agent-1", CaseStatus.ESCALATED, "Needs senior review");
        completeChecklist(number, "agent-1");
        service.changeStatus(number, "agent-1", CaseStatus.APPROVED, null);
        CaseDetail done = service.changeStatus(number, "agent-1", CaseStatus.COMPLETED, null);

        assertThat(done.view().requestCase().status()).isEqualTo(CaseStatus.COMPLETED);
        assertThat(done.view().flaggedByMe()).isTrue();
        assertThat(done.timeline()).extracting("eventType").containsExactly(
            CaseEventType.CREATED, CaseEventType.FLAGGED, CaseEventType.STATUS_CHANGED,
            CaseEventType.REQUIREMENT_UPDATED, CaseEventType.REQUIREMENT_UPDATED, CaseEventType.REQUIREMENT_UPDATED,
            CaseEventType.STATUS_CHANGED, CaseEventType.STATUS_CHANGED);
    }

    private void completeChecklist(String number, String agent) {
        for (CaseRequirement requirement : service.get(number, agent).requirements()) {
            service.updateRequirement(number, agent, requirement.code(), RequirementStatus.RECEIVED, null, null);
        }
    }

    @Test
    void aPersonalDetailsCaseGetsItsChecklistAndCannotBeApprovedUntilItIsDone() {
        String number = createCase("agent-1").view().requestCase().caseNumber();
        CaseDetail created = service.get(number, "agent-1");
        assertThat(created.requirements()).extracting(CaseRequirement::code).containsExactly(
            RequirementCode.NEW_DETAILS_STATED, RequirementCode.IDENTITY_DOCUMENT, RequirementCode.PROOF_OF_NEW_DETAILS);
        assertThat(created.view().requirementsOutstanding()).isTrue();

        service.changeStatus(number, "agent-1", CaseStatus.IN_REVIEW, null);
        assertThatThrownBy(() -> service.changeStatus(number, "agent-1", CaseStatus.APPROVED, null))
            .isInstanceOf(CaseValidationException.class);

        service.updateRequirement(number, "agent-1", RequirementCode.NEW_DETAILS_STATED, RequirementStatus.RECEIVED, null, null);
        service.updateRequirement(number, "agent-1", RequirementCode.IDENTITY_DOCUMENT, RequirementStatus.RECEIVED, null, null);
        service.updateRequirement(number, "agent-1", RequirementCode.PROOF_OF_NEW_DETAILS, RequirementStatus.NOT_APPLICABLE, null, "Phone change only");
        assertThat(service.changeStatus(number, "agent-1", CaseStatus.APPROVED, null).view().requestCase().status())
            .isEqualTo(CaseStatus.APPROVED);
    }

    @Test
    void changingTheCategoryReplacesTheChecklist() {
        String number = createCase("agent-1").view().requestCase().caseNumber();
        service.updateRequirement(number, "agent-1", RequirementCode.IDENTITY_DOCUMENT, RequirementStatus.RECEIVED, null, null);

        CaseDetail changed = service.edit(number, "agent-1", new UpdateCaseCommand(RequestCategory.TRANSACTION_DISPUTE, null, null, null));

        assertThat(changed.view().requestCase().classifiedBy()).isEqualTo(Classification.AGENT);
        assertThat(changed.requirements()).extracting(CaseRequirement::code).containsExactly(
            RequirementCode.TRANSACTION_DETAILS, RequirementCode.STATEMENT, RequirementCode.DISPUTE_REASON, RequirementCode.CARD_STATUS);
        assertThat(changed.requirements()).allMatch(r -> r.status() == RequirementStatus.PENDING);
        assertThat(service.edit(number, "agent-1", new UpdateCaseCommand(RequestCategory.GENERAL_ENQUIRY, null, null, null))
            .requirements()).isEmpty();
    }

    @Test
    void anEmailOpensAClassifiedCaseAndAReplyInItsThreadIsAddedToIt() {
        String agent = "agent-mail";
        MailMessage first = mail("gm-1", "thread-1", "Change of address", "I moved, see attached bill",
            List.of(new MailMessage.Attachment("att-1", "bill.pdf", "application/pdf", 1200)));
        String number = service.openFromEmail(first, new ClientContact("client-7", "Lim Mei Ling", "mei@example.com"),
            new Classification(RequestCategory.PERSONAL_DETAILS_CHANGE, 0.93, "Address change", "test-model", false), agent);

        CaseDetail opened = service.get(number, agent);
        assertThat(opened.view().requestCase().source()).isEqualTo(CaseSource.GMAIL);
        assertThat(opened.view().requestCase().clientEmail()).isEqualTo("mei@example.com");
        assertThat(opened.view().requestCase().classificationConfidence()).isEqualTo(0.93);
        assertThat(opened.messages()).hasSize(1);
        assertThat(opened.attachments()).extracting(CaseAttachment::filename).containsExactly("bill.pdf");
        assertThat(opened.timeline()).extracting("eventType").containsExactly(CaseEventType.CREATED, CaseEventType.CLASSIFIED);
        assertThat(service.isImported("gm-1")).isTrue();

        service.changeStatus(number, agent, CaseStatus.IN_REVIEW, null);
        service.changeStatus(number, agent, CaseStatus.NEEDS_INFORMATION, "Please send your NRIC");
        RequestCase open = service.openCaseInThread(agent, "thread-1").orElseThrow();
        service.recordClientReply(open.id(), mail("gm-2", "thread-1", "Re: Change of address", "Here is my NRIC",
            List.of(new MailMessage.Attachment("att-2", "nric.jpg", "image/jpeg", 900))));

        CaseDetail replied = service.get(number, agent);
        assertThat(replied.view().requestCase().status()).isEqualTo(CaseStatus.IN_REVIEW);
        assertThat(replied.messages()).hasSize(2);
        assertThat(replied.attachments()).hasSize(2);

        UUID nric = replied.attachments().get(1).id();
        CaseDetail matched = service.updateRequirement(number, agent, RequirementCode.IDENTITY_DOCUMENT, RequirementStatus.RECEIVED, nric, null);
        assertThat(matched.requirements()).filteredOn(r -> r.code() == RequirementCode.IDENTITY_DOCUMENT)
            .extracting(CaseRequirement::attachmentId).containsExactly(nric);

        service.changeStatus(number, agent, CaseStatus.REJECTED, "Withdrawn by client");
        assertThat(service.openCaseInThread(agent, "thread-1")).isEmpty();
    }

    @Autowired
    com.scrooge.crm.clientrequest.domain.priority.PriorityService priorities;

    @Test
    void anAgentsOwnRulesOrderAndFilterTheirCasesAndExplainEachPriority() {
        String agent = "agent-priority";
        String client = UUID.randomUUID().toString();
        String address = service.create(new CreateCaseCommand(RequestCategory.PERSONAL_DETAILS_CHANGE, "Lim Mei Ling", client, "New address"), agent)
            .view().requestCase().caseNumber();
        String hours = service.create(new CreateCaseCommand(RequestCategory.GENERAL_ENQUIRY, "Lim Mei Ling", client, "Opening hours"), agent)
            .view().requestCase().caseNumber();
        String stolen = service.create(new CreateCaseCommand(RequestCategory.TRANSACTION_DISPUTE, "Lim Mei Ling", client, "My card was stolen"), agent)
            .view().requestCase().caseNumber();
        service.create(new CreateCaseCommand(RequestCategory.TRANSACTION_DISPUTE, "Someone Else", client, "stolen too"), "agent-other");
        assertThat(priorities.rulesFor(agent).custom()).isFalse();

        priorities.save(agent, List.of(
            new com.scrooge.crm.clientrequest.domain.priority.PriorityRule(" Stolen ", new com.scrooge.crm.clientrequest.domain.priority.PriorityRule.Conditions(
                null, null, List.of("stolen"), null, null, null, null, null, null)),
            new com.scrooge.crm.clientrequest.domain.priority.PriorityRule("Questions", new com.scrooge.crm.clientrequest.domain.priority.PriorityRule.Conditions(
                java.util.EnumSet.of(RequestCategory.GENERAL_ENQUIRY), null, null, null, null, null, null, null, null))));
        assertThat(priorities.rulesFor(agent).rules().getFirst().name()).isEqualTo("Stolen");

        var ordered = service.list(agent, null, null, false, null, true, 0, 20).getContent();
        assertThat(ordered).extracting(v -> v.requestCase().caseNumber()).containsExactly(stolen, hours, address);
        assertThat(ordered.getFirst().priority().because()).containsExactly("the email mentions \"stolen\"");
        assertThat(ordered.get(2).priority()).isNull();
        assertThat(service.list(agent, null, null, false, 0, false, 0, 20).getContent())
            .extracting(v -> v.requestCase().caseNumber()).containsExactly(address);
        assertThat(service.list(agent, null, null, false, 2, false, 0, 20).getContent())
            .extracting(v -> v.requestCase().caseNumber()).containsExactly(hours);
        assertThat(service.get(stolen, agent).view().priority().rule()).isEqualTo("Stolen");

        service.changeStatus(stolen, agent, CaseStatus.REJECTED, "Duplicate");
        assertThat(service.list(agent, null, null, false, null, true, 0, 20).getContent())
            .extracting(v -> v.requestCase().caseNumber()).containsExactly(hours, address, stolen);
        assertThat(priorities.reset(agent).custom()).isFalse();
    }

    @Autowired
    com.scrooge.crm.clientrequest.domain.ReplyDraftUseRepository draftUses;

    @Test
    void aSentReplyRecordsHowMuchItChangedTheAgentsLatestDraft() {
        String agent = "agent-drafts";
        String number = service.openFromEmail(mail("gm-draft-1", "thread-draft", "Charged twice", "Charged twice for one order", List.of()),
            new ClientContact("client-draft", "Lim Mei Ling", "mei@example.com"),
            new Classification(RequestCategory.TRANSACTION_DISPUTE, 0.9, "Duplicate", "test-model", false), agent);
        service.recordDraft(number, agent, "template", null, "model-failed", 1, "Dear Mei Ling, we are checking the charge.");
        service.recordDraft(number, agent, "model", "test-model", null, 0, "Dear Mei Ling, we are looking into the double charge now.");
        var target = service.replyTarget(number, agent);
        service.recordReply(number, agent, target, new CaseService.SentMail("gm-sent-1", "agent@bank.example"),
            "Dear Mei Ling, we are looking into the double charge today.");

        UUID caseId = service.get(number, agent).view().requestCase().id();
        var uses = draftUses.findByCaseIdOrderByDraftedAtAsc(caseId);
        assertThat(uses).hasSize(2);
        assertThat(uses.get(0).sentAt()).isNull();  // the earlier draft was not the one used
        assertThat(uses.get(1).sentAt()).isNotNull();
        assertThat(uses.get(1).changedPercent()).isEqualTo(9);  // one word of eleven replaced
        assertThat(uses.get(1).replyMessageId()).isEqualTo(service.get(number, agent).messages().getLast().id());

        // A later reply with no new draft changes nothing; another agent cannot record a draft on this case.
        service.recordReply(number, agent, target, new CaseService.SentMail("gm-sent-2", "agent@bank.example"), "One more thing.");
        assertThat(draftUses.findByCaseIdOrderByDraftedAtAsc(caseId).get(1).changedPercent()).isEqualTo(9);
        assertThatThrownBy(() -> service.recordDraft(number, "agent-other", "model", "m", null, 0, "x"))
            .isInstanceOf(com.scrooge.crm.clientrequest.domain.CaseNotFoundException.class);
    }

    @Autowired
    com.scrooge.crm.clientrequest.domain.documents.AttachmentReadingRepository readingRepository;

    @Autowired
    com.scrooge.crm.clientrequest.domain.documents.DocumentCheckService documentChecks;

    @Test
    void whatWasReadOffADocumentIsStoredAndCheckedAgainstTheChecklist() {
        String agent = "agent-docs";
        String number = service.openFromEmail(mail("gm-doc-1", "thread-doc", "New address", "I moved to Blk 412 Bedok North Ave 2 #05-118, 460412.",
                List.of(new MailMessage.Attachment("att-doc", "bill.pdf", "application/pdf", 1200))),
            new ClientContact("client-doc", "Tan Wei Ming", "wm@example.com"),
            new Classification(RequestCategory.PERSONAL_DETAILS_CHANGE, 0.9, "Address", "test-model", false), agent);
        CaseAttachment bill = service.get(number, agent).attachments().getFirst();
        var reading = new com.scrooge.crm.clientrequest.domain.documents.AttachmentReading(bill.id());
        reading.read(new com.scrooge.crm.clientrequest.domain.documents.Extraction(
            com.scrooge.crm.clientrequest.domain.documents.DocumentKind.UTILITY_BILL, List.of("MR TAN WEI MING"),
            "BLK 412 BEDOK NORTH AVE 2 #05-118 SINGAPORE 460412", java.time.LocalDate.now().minusDays(10), null, "Lion City Utilities", null, null,
            List.of(), "Blk 412 Bedok North Ave 2 #05-118, 460412", null, java.util.Map.of("issueDate", "page 1, top right")),
            RequirementCode.PROOF_OF_NEW_DETAILS, List.of(), "test-model", Instant.now());
        readingRepository.save(reading);

        var stored = readingRepository.findById(bill.id()).orElseThrow();
        assertThat(stored.kind()).isEqualTo(com.scrooge.crm.clientrequest.domain.documents.DocumentKind.UTILITY_BILL);
        assertThat(stored.extraction().orElseThrow().foundAt()).containsEntry("issueDate", "page 1, top right");

        // Client Management is not running here, so the name cannot be compared; the rest is decided.
        var result = documentChecks.forCase(number, agent).getFirst();
        assertThat(result.requirement()).isEqualTo(RequirementCode.PROOF_OF_NEW_DETAILS);
        assertThat(result.checks()).extracting(c -> c.rule() + "=" + c.outcome())
            .containsExactly("kind=PASS", "name=UNKNOWN", "recent=PASS", "address=PASS");
    }

    @Test
    void aReplyIsOnlyPossibleOnACaseOpenedFromEmail() {
        String number = createCase("agent-1").view().requestCase().caseNumber();
        assertThatThrownBy(() -> service.replyTarget(number, "agent-1")).isInstanceOf(CaseNotRepliableException.class);
    }

    private static MailMessage mail(String id, String thread, String subject, String body, List<MailMessage.Attachment> attachments) {
        return new MailMessage(id, thread, "<" + id + "@mail.example.com>", "mei@example.com", "Lim Mei Ling", "agent@bank.example",
            subject, body, Instant.parse("2026-10-17T02:00:00Z"), attachments);
    }

    @Test
    void flagsArePrivateToTheAgentWhoSetThem() {
        String number = createCase("agent-1").view().requestCase().caseNumber();
        service.flag(number, "agent-1");
        service.flag(number, "agent-1");

        assertThat(service.get(number, "agent-1").view().flaggedByMe()).isTrue();
        assertThat(service.get(number, "agent-1").timeline()).filteredOn(e -> e.eventType() == CaseEventType.FLAGGED).hasSize(1);
        service.unflag(number, "agent-1");
        assertThat(service.get(number, "agent-1").view().flaggedByMe()).isFalse();
    }

    @Test
    void anotherAgentCannotSeeOrActOnTheCase() {
        String number = createCase("agent-1").view().requestCase().caseNumber();

        assertThatThrownBy(() -> service.get(number, "agent-2")).isInstanceOf(CaseNotFoundException.class);
        assertThatThrownBy(() -> service.changeStatus(number, "agent-2", CaseStatus.IN_REVIEW, null))
            .isInstanceOf(CaseNotFoundException.class);
        assertThat(service.list("agent-2", null, null, false, 0, 20).getContent())
            .noneMatch(v -> v.requestCase().caseNumber().equals(number));
    }

    @Test
    void illegalMovesAndMissingReasonsAreRejected() {
        String number = createCase("agent-1").view().requestCase().caseNumber();

        assertThatThrownBy(() -> service.changeStatus(number, "agent-1", CaseStatus.COMPLETED, null))
            .isInstanceOf(IllegalCaseTransitionException.class);
        assertThatThrownBy(() -> service.changeStatus(number, "agent-1", CaseStatus.ESCALATED, "  "))
            .isInstanceOf(CaseValidationException.class);
        assertThat(service.get(number, "agent-1").view().requestCase().status()).isEqualTo(CaseStatus.NEW);
    }

    @Test
    void closedCasesCannotBeEdited() {
        String number = createCase("agent-1").view().requestCase().caseNumber();
        service.changeStatus(number, "agent-1", CaseStatus.REJECTED, "Duplicate request");

        assertThatThrownBy(() -> service.edit(number, "agent-1", new UpdateCaseCommand(null, null, null, "new text")))
            .isInstanceOf(CaseLockedException.class);
    }

    @Test
    void flaggedOnlyListingReturnsJustTheCallersFlaggedCases() {
        String flagged = createCase("agent-3").view().requestCase().caseNumber();
        createCase("agent-3");
        service.flag(flagged, "agent-3");

        assertThat(service.list("agent-3", null, null, true, 0, 20).getContent())
            .extracting(v -> v.requestCase().caseNumber()).containsExactly(flagged);
    }
}
