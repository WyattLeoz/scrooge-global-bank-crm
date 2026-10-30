package com.scrooge.crm.engagementoutreach.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.support.Postgres17;
import java.math.BigDecimal;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** V2 data survives the additive audit, snapshot and development-receipt migrations. */
@Testcontainers
class Postgres17UpgradeIT {
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    @Test void upgradeAndRepeatValidationPreserveFactsAndAudit() throws Exception {
        Postgres17.requireVersion(POSTGRES,"outreach-v2-to-v7");
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(),POSTGRES.getUsername(),POSTGRES.getPassword());
        var configuration = Flyway.configure().dataSource(source).locations("classpath:db/migration");
        configuration.target("2").load().migrate();
        var jdbc = new JdbcTemplate(source);
        UUID client = UUID.randomUUID(), event = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO client_profile_snapshot VALUES (?, 'pg17-fixture', 'agent', 'Synthetic legacy client',
                '1980-01-01', '2020-01-01', 'ACTIVE', 'APPROVED', ARRAY['Savings'], 1, 10000.1234, 'SYNC', now())
            """,client);
        jdbc.update("""
            INSERT INTO domain_event(event_id,event_type,client_id,actor_id,correlation_id,occurred_at,payload)
            VALUES (?, 'ATTEMPT_LOGGED', ?, 'agent', 'pg17-upgrade', now(), '{"synthetic":true}')
            """,event,client);
        var latest = configuration.target("latest").load();
        assertThat(latest.migrate().migrationsExecuted).isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM development_seed_receipt", Integer.class)).isZero();
        latest.validate();
        assertThat(jdbc.queryForObject("SELECT total_initial_deposit FROM client_profile_snapshot WHERE client_id=?",BigDecimal.class,client))
            .isEqualByComparingTo("10000.1234");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM domain_event WHERE event_id=?",Integer.class,event)).isEqualTo(1);
        String envelope = "{\"fixture\":\"opaque persisted encrypted wire request\"}";
        jdbc.update("INSERT INTO shared_audit_envelope(event_id,request_body) VALUES (?,?)",event,envelope);
        // V4 must permit source account names wider than V1's 20 characters and unrestricted exact numeric.
        jdbc.update("UPDATE client_profile_snapshot SET account_types=ARRAY[?],total_initial_deposit=? WHERE client_id=?",
            "Synthetic account type over 20 chars",new BigDecimal("12345678901234567890.12345678"),client);
        assertThat(latest.migrate().migrationsExecuted).isZero();
        latest.validate();
        assertThat(jdbc.queryForObject("SELECT total_initial_deposit FROM client_profile_snapshot WHERE client_id=?",BigDecimal.class,client))
            .isEqualByComparingTo("12345678901234567890.12345678");
        assertThat(jdbc.queryForObject("SELECT request_body FROM shared_audit_envelope WHERE event_id=?",String.class,event)).isEqualTo(envelope);
    }
    @Test void versionSixDefinitionsRunsAndReservationsSurviveStepMigration() {
        String url=POSTGRES.getJdbcUrl()+(POSTGRES.getJdbcUrl().contains("?")?"&":"?")+"currentSchema=workflow_upgrade";
        var source=new DriverManagerDataSource(url,POSTGRES.getUsername(),POSTGRES.getPassword());
        var configuration=Flyway.configure().dataSource(source).schemas("workflow_upgrade").defaultSchema("workflow_upgrade").locations("classpath:db/migration");
        configuration.target("6").load().migrate();
        var jdbc=new JdbcTemplate(source);
        UUID client=UUID.randomUUID(), campaign=UUID.randomUUID(), workflow=UUID.randomUUID(), version=UUID.randomUUID(), run=UUID.randomUUID();
        jdbc.update("INSERT INTO client_profile_snapshot(client_id,legal_entity_id,owning_agent_id,display_name,date_of_birth,relationship_start,client_lifecycle,verification_status,source,synced_at) VALUES (?,'sg','agent','Legacy synthetic','1980-01-01','2020-01-01','ACTIVE','APPROVED','DEMO_SEED',now())",client);
        jdbc.update("INSERT INTO campaign(campaign_id,legal_entity_id,name,kind,status,start_date,attempt_cap,criteria,created_by,created_at,updated_at) VALUES (?,'sg','Legacy Check-in','LIFECYCLE','ACTIVE',CURRENT_DATE,3,'{\"all\":[]}','agent',now(),now())",campaign);
        var definition=com.scrooge.crm.engagementoutreach.domain.workflow.WorkflowDefinition.standard();
        var json=com.scrooge.crm.engagementoutreach.domain.workflow.WorkflowDefinition.JSON;
        jdbc.update("INSERT INTO outreach_workflow(workflow_id,campaign_id,owner_id,draft) VALUES (?,?,?,?::jsonb)",workflow,campaign,"agent",json.writeValueAsString(definition));
        jdbc.update("INSERT INTO outreach_workflow_version VALUES (?,?,?::jsonb,now())",version,workflow,json.writeValueAsString(definition));
        jdbc.update("UPDATE outreach_workflow SET published_version=? WHERE workflow_id=?",version,workflow);
        var now=java.time.Instant.now();
        var legacy=new com.scrooge.crm.engagementoutreach.domain.workflow.WorkflowStore.Run(run,workflow,version,campaign,client,"agent","legacy-occasion","WAITING","CAPTURED",now,now.plusSeconds(86400*5),now.plusSeconds(86400*45),"Hello","Synthetic legacy body",null,"NONE");
        var payload=(tools.jackson.databind.node.ObjectNode)json.valueToTree(legacy);
        payload.remove("nextStep"); payload.remove("progress"); payload.remove("clientName");
        jdbc.update("INSERT INTO outreach_workflow_run VALUES (?,?,?,?,?,?,?::jsonb)",run,workflow,version,campaign,client,"legacy-occasion",payload.toString());
        jdbc.update("INSERT INTO outreach_workflow_dispatch VALUES (?,?,?,now())",run,client,campaign);
        var latest=configuration.target("latest").load();
        assertThat(latest.migrate().migrationsExecuted).isEqualTo(1); latest.validate();
        assertThat(jdbc.queryForObject("SELECT step_id FROM outreach_workflow_dispatch WHERE run_id=?",String.class,run)).isEqualTo("legacy-email");
        String retained=jdbc.queryForObject("SELECT payload::text FROM outreach_workflow_run WHERE run_id=?",String.class,run);
        var decoded=json.readValue(retained,com.scrooge.crm.engagementoutreach.domain.workflow.WorkflowStore.Run.class);
        assertThat(decoded.progress()).isEmpty(); assertThat(decoded.dueAt()).isEqualTo(legacy.dueAt());
        assertThat(com.scrooge.crm.engagementoutreach.domain.workflow.WorkflowDefinition.parse(jdbc.queryForObject("SELECT definition::text FROM outreach_workflow_version WHERE version_id=?",String.class,version))).isEqualTo(definition);
        jdbc.update("INSERT INTO outreach_workflow_dispatch(run_id,client_id,campaign_id,reserved_at,step_id) VALUES (?,?,?,now(),'email-2')",run,client,campaign);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outreach_workflow_dispatch WHERE run_id=?",Integer.class,run)).isEqualTo(2);
    }
}
