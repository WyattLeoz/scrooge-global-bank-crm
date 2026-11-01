package com.scrooge.crm.clientrequest.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientrequest.domain.memory.ClientAgendaService;
import com.scrooge.crm.clientrequest.domain.memory.MeetingDebrief.Outcome;
import com.scrooge.crm.clientrequest.domain.memory.MeetingDebriefRepository;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** V18 applies on top of V1 to V17, and an agent's first answer to a debrief prompt is the one kept. */
@SpringBootTest
@ActiveProfiles("local")
@Testcontainers(disabledWithoutDocker = true)
class MeetingDebriefsIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    ClientAgendaService agenda;

    @Autowired
    MeetingDebriefRepository debriefs;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void eachAgentAnswersOncePerMeetingAndClient() {
        agenda.record("debrief-agent-1", "evt-1", "c-1", Outcome.DISMISSED);
        agenda.record("debrief-agent-1", "evt-1", "c-1", Outcome.DEBRIEFED);
        agenda.record("debrief-agent-1", "evt-1", "c-2", Outcome.DEBRIEFED);
        agenda.record("debrief-agent-2", "evt-1", "c-1", Outcome.DEBRIEFED);

        assertThat(debriefs.findByAgentIdAndEventIdIn("debrief-agent-1", List.of("evt-1", "evt-2")))
            .extracting(d -> d.clientId() + "/" + d.outcome())
            .containsExactlyInAnyOrder("c-1/DISMISSED", "c-2/DEBRIEFED");
        assertThat(debriefs.findByAgentIdAndEventIdIn("debrief-agent-2", List.of("evt-1"))).hasSize(1);
    }

    @Test
    void onlyTheTwoOutcomesCanBeStored() {
        assertThatThrownBy(() -> jdbc.update("""
            INSERT INTO client_meeting_debrief (id, agent_id, event_id, client_id, outcome, recorded_at)
            VALUES (gen_random_uuid(), 'debrief-agent-3', 'evt-1', 'c-1', 'LATER', now())"""))
            .isInstanceOf(DataIntegrityViolationException.class);
    }
}
