package com.scrooge.crm.engagementoutreach.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.engagementoutreach.support.Postgres17;
import java.math.BigDecimal;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Earlier data survives every later migration, and the previous release keeps working after V8 and V9. */
@Testcontainers
class Postgres17UpgradeIT {
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    @Test void upgradeAndRepeatValidationPreserveFactsAndAudit() throws Exception {
        Postgres17.requireVersion(POSTGRES,"outreach-v2-to-latest");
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
        var eight = configuration.target("8").load();
        assertThat(eight.migrate().migrationsExecuted).isEqualTo(6);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM development_seed_receipt", Integer.class)).isZero();
        eight.validate();
        assertThat(jdbc.queryForObject("SELECT total_initial_deposit FROM client_profile_snapshot WHERE client_id=?",BigDecimal.class,client))
            .isEqualByComparingTo("10000.1234");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM domain_event WHERE event_id=?",Integer.class,event)).isEqualTo(1);
        String envelope = "{\"fixture\":\"opaque persisted encrypted wire request\"}";
        jdbc.update("INSERT INTO shared_audit_envelope(event_id,request_body) VALUES (?,?)",event,envelope);
        // V4 must permit source account names wider than V1's 20 characters and unrestricted exact numeric.
        jdbc.update("UPDATE client_profile_snapshot SET account_types=ARRAY[?],total_initial_deposit=? WHERE client_id=?",
            "Synthetic account type over 20 chars",new BigDecimal("12345678901234567890.12345678"),client);
        assertThat(eight.migrate().migrationsExecuted).isZero();
        eight.validate();
        assertThat(jdbc.queryForObject("SELECT total_initial_deposit FROM client_profile_snapshot WHERE client_id=?",BigDecimal.class,client))
            .isEqualByComparingTo("12345678901234567890.12345678");
        assertThat(jdbc.queryForObject("SELECT request_body FROM shared_audit_envelope WHERE event_id=?",String.class,event)).isEqualTo(envelope);
        // V9 drops the copy and the seed receipts; events and their audit envelopes stay.
        var latest = configuration.target("latest").load();
        assertThat(latest.migrate().migrationsExecuted).isEqualTo(1);
        latest.validate();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM domain_event WHERE event_id=?",Integer.class,event)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT request_body FROM shared_audit_envelope WHERE event_id=?",String.class,event)).isEqualTo(envelope);
    }
    @Test void versionEightBackfillsEntitiesDropsTheCopyReferencesAndKeepsThePreviousReleaseWorking() {
        String url=POSTGRES.getJdbcUrl()+(POSTGRES.getJdbcUrl().contains("?")?"&":"?")+"currentSchema=v8_upgrade";
        var source=new DriverManagerDataSource(url,POSTGRES.getUsername(),POSTGRES.getPassword());
        var configuration=Flyway.configure().dataSource(source).schemas("v8_upgrade").defaultSchema("v8_upgrade").locations("classpath:db/migration");
        configuration.target("7").load().migrate();
        var jdbc=new JdbcTemplate(source);
        UUID client=UUID.randomUUID(), attempt=UUID.randomUUID(), callback=UUID.randomUUID(), closure=UUID.randomUUID();
        snapshot(jdbc,client);
        jdbc.update("INSERT INTO engagement_state(client_id,state,state_since,last_activity_at,computed_at) VALUES (?,'ACTIVE',now(),now(),now())",client);
        attempt(jdbc,attempt,client,"CALLBACK_REQUESTED","now() + interval '1 day'");
        jdbc.update("INSERT INTO scheduled_callback(callback_id,client_id,agent_id,due_at,source_attempt_id,status) VALUES (?,?,'agent',now() + interval '1 day',?,'OPEN')",callback,client,attempt);
        jdbc.update("INSERT INTO client_closure(closure_id,client_id,reason,closed_by,closed_at) VALUES (?,?,'DECEASED','admin',now())",closure,client);

        var eight=configuration.target("8").load();
        assertThat(eight.migrate().migrationsExecuted).isEqualTo(1);
        eight.validate();
        for (String table:new String[]{"contact_attempt","scheduled_callback","client_closure"}) {
            assertThat(jdbc.queryForObject("SELECT legal_entity_id FROM "+table+" WHERE client_id=?",String.class,client)).as(table).isEqualTo("v8-entity");
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_constraint WHERE contype='f' AND confrelid='v8_upgrade.client_profile_snapshot'::regclass",Integer.class)).isZero();

        // The new release records history for a client Outreach never copied.
        UUID uncopied=UUID.randomUUID(), uncopiedAttempt=UUID.randomUUID();
        jdbc.update("""
            INSERT INTO contact_attempt(attempt_id,client_id,agent_id,legal_entity_id,direction,channel,purpose,outcome,callback_at,
                occurred_at,recorded_at,recorded_by,idempotency_key,source)
            VALUES (?,?,'agent','v8-entity','OUTBOUND','PHONE','RELATIONSHIP','CALLBACK_REQUESTED',now() + interval '1 day',now(),now(),'agent',?,'AGENT')
            """,uncopiedAttempt,uncopied,"new-"+uncopiedAttempt);
        jdbc.update("INSERT INTO scheduled_callback(callback_id,client_id,agent_id,legal_entity_id,due_at,source_attempt_id,status) VALUES (?,?,'agent','v8-entity',now() + interval '1 day',?,'OPEN')",UUID.randomUUID(),uncopied,uncopiedAttempt);
        jdbc.update("INSERT INTO client_closure(closure_id,client_id,legal_entity_id,reason,closed_by,closed_at) VALUES (?,?,'v8-entity','DO_NOT_CONTACT','agent',now())",UUID.randomUUID(),uncopied);

        // The previous release, still running during the rollout, writes as it always did.
        UUID legacy=UUID.randomUUID(), legacyAttempt=UUID.randomUUID();
        snapshot(jdbc,legacy);
        jdbc.update("INSERT INTO engagement_state(client_id,state,state_since,last_activity_at,computed_at) VALUES (?,'ACTIVE',now(),now(),now())",legacy);
        jdbc.update("INSERT INTO engagement_transition(transition_id,client_id,from_state,to_state,reason_code,reason_text,triggered_by,occurred_at) VALUES (?,?,'QUIET','ACTIVE','CONTACT_REACHED','Reached','agent',now())",UUID.randomUUID(),legacy);
        attempt(jdbc,legacyAttempt,legacy,"CONNECTED",null);
        assertThat(jdbc.queryForObject("SELECT legal_entity_id FROM contact_attempt WHERE attempt_id=?",String.class,legacyAttempt)).isNull();
        assertThat(jdbc.queryForObject("SELECT client_id FROM engagement_state WHERE client_id=? FOR UPDATE",UUID.class,legacy)).isEqualTo(legacy);

        assertThat(eight.migrate().migrationsExecuted).isZero();
        eight.validate();
    }
    @Test void versionNineBackfillsEntitiesRemovesTheSeedAndRetiredTablesAndKeepsThePreviousReleaseWorking() {
        String url=POSTGRES.getJdbcUrl()+(POSTGRES.getJdbcUrl().contains("?")?"&":"?")+"currentSchema=v9_upgrade";
        var source=new DriverManagerDataSource(url,POSTGRES.getUsername(),POSTGRES.getPassword());
        var configuration=Flyway.configure().dataSource(source).schemas("v9_upgrade").defaultSchema("v9_upgrade").locations("classpath:db/migration");
        configuration.target("8").load().migrate();
        var jdbc=new JdbcTemplate(source);
        // Written by the release before V8 during its rollout: no legal entity, for a client in its copy.
        UUID legacy=UUID.randomUUID(), legacyAttempt=UUID.randomUUID();
        snapshot(jdbc,legacy);
        attempt(jdbc,legacyAttempt,legacy,"CALLBACK_REQUESTED","now() + interval '1 day'");
        jdbc.update("INSERT INTO scheduled_callback(callback_id,client_id,agent_id,due_at,source_attempt_id,status) VALUES (?,?,'agent',now() + interval '1 day',?,'OPEN')",UUID.randomUUID(),legacy,legacyAttempt);
        jdbc.update("INSERT INTO client_closure(closure_id,client_id,reason,closed_by,closed_at) VALUES (?,?,'DO_NOT_CONTACT','agent',now())",UUID.randomUUID(),legacy);
        // The retired dev seed's history and the callback it booked, which an Agent's call later resolved.
        UUID seeded=UUID.randomUUID(), seedAttempt=UUID.randomUUID(), agentAttempt=UUID.randomUUID();
        jdbc.update("""
            INSERT INTO contact_attempt(attempt_id,client_id,agent_id,legal_entity_id,direction,channel,purpose,outcome,callback_at,notes,
                occurred_at,recorded_at,recorded_by,idempotency_key,source)
            VALUES (?,?,'agent','v8-entity','OUTBOUND','PHONE','RELATIONSHIP','CALLBACK_REQUESTED',now(),'[DEV] Synthetic outreach history',
                now() - interval '3 days',now(),'system',?,'DEMO_SEED')
            """,seedAttempt,seeded,"dev-seed-"+seedAttempt);
        jdbc.update("""
            INSERT INTO contact_attempt(attempt_id,client_id,agent_id,legal_entity_id,direction,channel,purpose,outcome,
                occurred_at,recorded_at,recorded_by,idempotency_key,source)
            VALUES (?,?,'agent','v8-entity','OUTBOUND','PHONE','RELATIONSHIP','CONNECTED',now(),now(),'agent',?,'AGENT')
            """,agentAttempt,seeded,"agent-"+agentAttempt);
        jdbc.update("INSERT INTO attempt_log_response(attempt_id,response,created_at) VALUES (?,'{}',now())",agentAttempt);
        jdbc.update("INSERT INTO scheduled_callback(callback_id,client_id,agent_id,legal_entity_id,due_at,source_attempt_id,status,resolved_by_attempt_id,resolved_at) VALUES (?,?,'agent','v8-entity',now(),?,'DONE',?,now())",UUID.randomUUID(),seeded,seedAttempt,agentAttempt);

        var latest=configuration.target("latest").load();
        assertThat(latest.migrate().migrationsExecuted).isEqualTo(1);
        latest.validate();
        for (String table:new String[]{"contact_attempt","scheduled_callback","client_closure"}) {
            assertThat(jdbc.queryForObject("SELECT legal_entity_id FROM "+table+" WHERE client_id=?",String.class,legacy)).as(table).isEqualTo("v8-entity");
        }
        assertThat(jdbc.queryForList("SELECT attempt_id FROM contact_attempt WHERE client_id=?",UUID.class,seeded)).containsExactly(agentAttempt);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM scheduled_callback WHERE client_id=?",Integer.class,seeded)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attempt_log_response WHERE attempt_id=?",Integer.class,agentAttempt)).isEqualTo(1);
        for (String table:new String[]{"client_profile_snapshot","campaign","engagement_state","outreach_workflow","snapshot_sync_run","development_seed_receipt","scheduled_job_run"}) {
            assertThat(jdbc.queryForObject("SELECT to_regclass(?) IS NULL",Boolean.class,"v9_upgrade."+table)).as(table).isTrue();
        }

        // The previous release writes as it does today: with a legal entity and no campaign columns.
        UUID current=UUID.randomUUID(), currentAttempt=UUID.randomUUID();
        jdbc.update("""
            INSERT INTO contact_attempt(attempt_id,client_id,agent_id,legal_entity_id,direction,channel,purpose,outcome,callback_at,
                occurred_at,recorded_at,recorded_by,idempotency_key,source)
            VALUES (?,?,'agent','v8-entity','OUTBOUND','PHONE','RELATIONSHIP','CALLBACK_REQUESTED',now() + interval '1 day',now(),now(),'agent',?,'AGENT')
            """,currentAttempt,current,"new-"+currentAttempt);
        jdbc.update("INSERT INTO scheduled_callback(callback_id,client_id,agent_id,legal_entity_id,due_at,source_attempt_id,status) VALUES (?,?,'agent','v8-entity',now() + interval '1 day',?,'OPEN')",UUID.randomUUID(),current,currentAttempt);
        jdbc.update("INSERT INTO client_closure(closure_id,client_id,legal_entity_id,reason,closed_by,closed_at) VALUES (?,?,'v8-entity','DO_NOT_CONTACT','agent',now())",UUID.randomUUID(),current);
        assertThatThrownBy(() -> attempt(jdbc,UUID.randomUUID(),current,"CONNECTED",null)).isInstanceOf(DataIntegrityViolationException.class);

        assertThat(latest.migrate().migrationsExecuted).isZero();
        latest.validate();
    }
    private static void snapshot(JdbcTemplate jdbc, UUID client) {
        jdbc.update("INSERT INTO client_profile_snapshot(client_id,legal_entity_id,owning_agent_id,display_name,date_of_birth,relationship_start,client_lifecycle,verification_status,source,synced_at) VALUES (?,'v8-entity','agent','Synthetic upgrade client','1980-01-01','2020-01-01','ACTIVE','APPROVED','SYNC',now())",client);
    }
    /** An attempt as the previous release writes it: no legal entity column. */
    private static void attempt(JdbcTemplate jdbc, UUID attempt, UUID client, String outcome, String callbackAt) {
        jdbc.update("INSERT INTO contact_attempt(attempt_id,client_id,agent_id,direction,channel,purpose,outcome,callback_at,occurred_at,recorded_at,recorded_by,idempotency_key,source) VALUES (?,?,'agent','OUTBOUND','PHONE','RELATIONSHIP','"+outcome+"',"+(callbackAt==null?"NULL":callbackAt)+",now(),now(),'agent',?,'AGENT')",attempt,client,"old-"+attempt);
    }
}
