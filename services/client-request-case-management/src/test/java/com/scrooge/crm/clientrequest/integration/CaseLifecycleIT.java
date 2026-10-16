package com.scrooge.crm.clientrequest.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientrequest.domain.CaseDetail;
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

    private CaseDetail createCase(String agent) {
        return service.create(new CreateCaseCommand(RequestCategory.PERSONAL_DETAILS_CHANGE, "Tan Wei Ming", "CLI-1001", "Moved"), agent);
    }

    @Test
    void agentCanTakeACaseThroughTheWholeCycle() {
        CaseDetail created = createCase("agent-1");
        String number = created.view().requestCase().caseNumber();
        assertThat(number).matches("CASE-\\d{4}-\\d+");
        assertThat(created.view().requestCase().status()).isEqualTo(CaseStatus.NEW);

        service.flag(number, "agent-1");
        service.changeStatus(number, "agent-1", CaseStatus.ESCALATED, "Needs senior review");
        service.changeStatus(number, "agent-1", CaseStatus.APPROVED, null);
        CaseDetail done = service.changeStatus(number, "agent-1", CaseStatus.COMPLETED, null);

        assertThat(done.view().requestCase().status()).isEqualTo(CaseStatus.COMPLETED);
        assertThat(done.view().flaggedByMe()).isTrue();
        assertThat(done.timeline()).extracting("eventType").containsExactly(
            CaseEventType.CREATED, CaseEventType.FLAGGED,
            CaseEventType.STATUS_CHANGED, CaseEventType.STATUS_CHANGED, CaseEventType.STATUS_CHANGED);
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