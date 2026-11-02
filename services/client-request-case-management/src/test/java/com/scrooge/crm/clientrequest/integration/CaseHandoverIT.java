package com.scrooge.crm.clientrequest.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.AuditOutboxRepository;
import com.scrooge.crm.clientrequest.domain.CaseEventRepository;
import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.CaseStatus;
import com.scrooge.crm.clientrequest.domain.CreateCaseCommand;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import com.scrooge.crm.clientrequest.domain.RequestCaseRepository;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.StaffReadScope;
import com.scrooge.crm.clientrequest.domain.handover.CaseHandoverService;
import com.scrooge.crm.clientrequest.domain.handover.ClientOwnersPort;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** An admin's handover moves an agent's open cases to the agents Client Management now gives their clients, and says so. */
@SpringBootTest
@ActiveProfiles("local")
@Testcontainers(disabledWithoutDocker = true)
class CaseHandoverIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    static final String MOVED_CLIENT = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    static final String STAYING_CLIENT = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
    static final UUID NEW_AGENT = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc");

    @Autowired
    CaseService cases;

    @Autowired
    RequestCaseRepository repository;

    @Autowired
    CaseEventRepository events;

    @Autowired
    AuditOutboxRepository auditOutbox;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    Clock clock;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    ClientOwnersPort owners;

    /** The handover service as an admin, or not, would get it from the staff guard's live check. */
    private CaseHandoverService handovers(boolean admin) {
        StaffReadScope staff = new StaffReadScope() {
            @Override
            public boolean isAdministratorCaller() {
                return admin;
            }
        };
        return new CaseHandoverService(repository, events, auditOutbox, owners, staff, transactions, clock);
    }

    /** As the case service assigns a local header sign-in's cases. */
    static UUID userOf(String agentId) {
        return UUID.nameUUIDFromBytes(("local-agent:" + agentId).getBytes(StandardCharsets.UTF_8));
    }

    private String open(String agent, String clientRef) {
        return cases.create(new CreateCaseCommand(RequestCategory.GENERAL_ENQUIRY, "Priya Nair", clientRef, "When does my FD mature?"), agent)
            .view().requestCase().caseNumber();
    }

    @Test
    void openCasesFollowTheirClientsToTheirNewAgentOnceWithATimelineEntryAndAudit() {
        String moving = open("handover-agent-1", MOVED_CLIENT);
        String staying = open("handover-agent-1", STAYING_CLIENT);
        UUID from = userOf("handover-agent-1");
        when(owners.owners(any())).thenReturn(Map.of(MOVED_CLIENT, NEW_AGENT, STAYING_CLIENT, from));

        CaseHandoverService.Handover handover = handovers(true).handOver(from, "admin-1");

        assertThat(handover.moved()).containsExactly(moving);
        assertThat(handover.stayed()).isEqualTo(1);
        RequestCase moved = repository.findByCaseNumber(moving).orElseThrow();
        assertThat(moved.assignedUserId()).isEqualTo(NEW_AGENT);
        assertThat(repository.findByCaseNumber(staying).orElseThrow().assignedUserId()).isEqualTo(from);
        assertThat(jdbc.queryForObject("select note from client_request.case_event where case_id = ? and actor_id = 'admin-1'",
            String.class, moved.id())).isEqualTo("Moved with the client to their new agent");
        assertThat(jdbc.queryForList("select action from client_request.audit_outbox where case_id = ? and actor_id = 'admin-1'",
            String.class, moved.id())).containsExactly("CASE_HANDED_OVER");

        assertThat(handovers(true).handOver(from, "admin-1").moved()).isEmpty();
    }

    @Test
    void aRecentlyCompletedCaseStaysButItsCheckInGoesToTheClientsNewAgentAndBackAgain() {
        String done = open("handover-agent-3", MOVED_CLIENT);
        cases.changeStatus(done, "handover-agent-3", CaseStatus.IN_REVIEW, null);
        cases.changeStatus(done, "handover-agent-3", CaseStatus.APPROVED, null);
        cases.changeStatus(done, "handover-agent-3", CaseStatus.COMPLETED, null);
        UUID from = userOf("handover-agent-3");
        UUID to = userOf("handover-agent-4");
        when(owners.owners(any())).thenReturn(Map.of(MOVED_CLIENT, to));

        CaseHandoverService.Handover handover = handovers(true).handOver(from, "admin-1");

        assertThat(handover.moved()).isEmpty();
        assertThat(handover.checkIns()).containsExactly(done);
        RequestCase fixed = repository.findByCaseNumber(done).orElseThrow();
        assertThat(fixed.assignedUserId()).isEqualTo(from);
        assertThat(fixed.checksInWith(to)).isTrue();
        assertThat(cases.clientCases("handover-agent-3").completed()).isEmpty();
        assertThat(cases.clientCases("handover-agent-4").completed()).singleElement().satisfies(c -> {
            assertThat(c.requestCase().caseNumber()).isEqualTo(done);
            assertThat(c.handedOver()).isTrue();
        });
        assertThat(jdbc.queryForObject("select count(*) from client_request.case_event where case_id = ? and note = ?",
            Integer.class, fixed.id(), "Check-in passed to the client's new agent")).isEqualTo(1);
        assertThat(jdbc.queryForList("select action from client_request.audit_outbox where case_id = ? and actor_id = 'admin-1'",
            String.class, fixed.id())).containsExactly("CASE_CHECK_IN_HANDED_OVER");
        assertThat(handovers(true).handOver(from, "admin-1").checkIns()).isEmpty();

        // Handed back, the agent who completed it checks in as on any of their own cases.
        when(owners.owners(any())).thenReturn(Map.of(MOVED_CLIENT, from));
        assertThat(handovers(true).handOver(to, "admin-1").checkIns()).containsExactly(done);
        assertThat(cases.clientCases("handover-agent-4").completed()).isEmpty();
        assertThat(cases.clientCases("handover-agent-3").completed()).singleElement()
            .satisfies(c -> assertThat(c.handedOver()).isFalse());
    }

    @Test
    void onlyAnAdminCanHandOver() {
        assertThatThrownBy(() -> handovers(false).handOver(userOf("handover-agent-2"), "handover-agent-2"))
            .isInstanceOf(CaseHandoverService.AdminsOnly.class);
    }
}
