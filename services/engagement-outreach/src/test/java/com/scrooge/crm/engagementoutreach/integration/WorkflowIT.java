package com.scrooge.crm.engagementoutreach.integration;

import static com.scrooge.crm.engagementoutreach.support.TestJwt.*;

import static org.assertj.core.api.Assertions.*;

import com.scrooge.crm.engagementoutreach.domain.workflow.*;
import com.scrooge.crm.engagementoutreach.support.*;

import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.*;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/** Synthetic, real PostgreSQL execution. No AWS, recipient data, or waiting for days. */
@Testcontainers
@SpringBootTest(
        properties = {
            "crm.outreach.demo.seed-on-startup=false",
            "crm.outreach.workflow.model=fake"
        })
@AutoConfigureMockMvc
@Import({TestJwt.Config.class, WorkflowIT.Time.class})
class WorkflowIT {
    @Container @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    @TestConfiguration
    static class Time {
        @Bean
        @Primary
        MutableClock movableClock() {
            return new MutableClock();
        }
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired WorkflowService workflows;
    @Autowired WorkflowExecutionService runner;
    @Autowired WorkflowStore store;
    @Autowired WorkflowDrafter drafter;
    @Autowired org.springframework.cache.CacheManager caches;
    @Autowired MutableClock clock;
    @Autowired MockMvcTester mvc;
    UUID campaign, id, a, b, recent, suppressed;

    @BeforeEach
    void fixtures() {
        jdbc.execute("TRUNCATE campaign,client_profile_snapshot,domain_event CASCADE");
        caches.getCache("activeCampaigns").clear();
        campaign = UUID.randomUUID();
        id = UUID.randomUUID();
        a = UUID.randomUUID();
        b = UUID.randomUUID();
        recent = UUID.randomUUID();
        suppressed = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO"
                    + " campaign(campaign_id,legal_entity_id,name,kind,status,start_date,attempt_cap,criteria,created_by,created_at,updated_at)"
                    + " VALUES (?,'sg','Synthetic"
                    + " Check-in','LIFECYCLE','ACTIVE',CURRENT_DATE-1,3,'{\"all\":[{\"field\":\"ageYears\",\"op\":\"gte\",\"value\":18}]}',?,now(),now())",
                campaign,
                NADIA);
        for (UUID client : List.of(a, b, recent, suppressed)) {
            jdbc.update(
                    "INSERT INTO"
                        + " client_profile_snapshot(client_id,legal_entity_id,owning_agent_id,display_name,date_of_birth,relationship_start,client_lifecycle,verification_status,source,synced_at)"
                        + " VALUES"
                        + " (?,'sg',?,?,'1980-01-01',CURRENT_DATE-400,'ACTIVE','APPROVED','DEMO_SEED',now())",
                    client,
                    MAYA,
                    client.equals(a)
                            ? "Ada Synthetic"
                            : client.equals(b)
                                    ? "Ben Synthetic"
                                    : client.equals(recent)
                                            ? "Recent Synthetic"
                                            : "Suppressed Synthetic");
            jdbc.update(
                    "INSERT INTO"
                        + " engagement_state(client_id,state,state_since,last_activity_at,last_successful_contact_at,computed_at)"
                        + " VALUES (?,'QUIET',now()-interval '200 days',now()-interval '200"
                        + " days',?,now())",
                    client,
                    client.equals(recent)
                            ? OffsetDateTime.now()
                            : OffsetDateTime.now().minusDays(200));
        }
        jdbc.update(
                "INSERT INTO channel_suppression VALUES (?,'EMAIL','CLIENT_REQUEST',now(),NULL)",
                suppressed);
    }

    WorkflowStore.Workflow saveAndPublish() {
        var proposal =
                drafter.generate(
                        com.scrooge.crm.engagementoutreach.infrastructure.workflow
                                .WorkflowModelAdapter.EXAMPLE,
                        null);
        var w = workflows.save(MAYA, false, id, campaign, proposal.definition(), 0);
        return workflows.publish(MAYA, false, id, w.revision());
    }

    List<WorkflowStore.Run> own() {
        return runner.history(MAYA, id);
    }

    @Test
    void promptPreviewPublishCaptureReplyAndOnlyNonrespondingFollowUp() {
        var d = WorkflowDefinition.standard();
        long events = jdbc.queryForObject("SELECT count(*) FROM domain_event", Long.class);
        var preview = runner.preview(MAYA, campaign, d);
        assertThat(preview.stream().filter(p -> p.clientId().equals(a) || p.clientId().equals(b)))
                .allMatch(WorkflowExecutionService.Audience::included);
        assertThat(
                        preview.stream()
                                .filter(
                                        p ->
                                                p.clientId().equals(recent)
                                                        || p.clientId().equals(suppressed)))
                .noneMatch(WorkflowExecutionService.Audience::included);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM domain_event", Long.class))
                .isEqualTo(events);
        var w = saveAndPublish();
        assertThat(own()).isEmpty();
        var runs = runner.tick(MAYA, id);
        assertThat(runs).hasSize(2).allMatch(r -> r.messageStatus().equals("CAPTURED"));
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM contact_attempt WHERE client_id IN (?,?)",
                                Long.class,
                                a,
                                b))
                .isZero();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM scheduled_callback WHERE client_id IN (?,?)",
                                Long.class,
                                a,
                                b))
                .isZero();
        var ar = runs.stream().filter(r -> r.clientId().equals(a)).findFirst().orElseThrow();
        runner.respond(MAYA, id, ar.id());
        runner.respond(MAYA, id, ar.id());
        clock.advance(Duration.ofDays(8));
        runner.tick(MAYA, id);
        runner.tick(MAYA, id);
        assertThat(own()).hasSize(2);
        assertThat(own().stream().filter(r -> r.taskStatus().equals("OPEN")))
                .singleElement()
                .satisfies(r -> assertThat(r.clientId()).isEqualTo(b));
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM contact_attempt WHERE client_id=?",
                                Long.class,
                                a))
                .isEqualTo(1);
        // Publishing keeps the original run version and rejects stale revision / version SQL
        // mutation.
        var edited = new WorkflowDefinition(1, "CHECK_IN", 6, d.email(), 10, d.followUp());
        var saved = workflows.save(MAYA, false, id, campaign, edited, w.revision());
        var published = workflows.publish(MAYA, false, id, saved.revision());
        assertThat(own()).allMatch(r -> r.versionId().equals(w.publishedVersion()));
        assertThat(published.publishedVersion()).isNotEqualTo(w.publishedVersion());
        assertThatThrownBy(() -> workflows.publish(MAYA, false, id, saved.revision()))
                .hasMessageContaining("reload");
        assertThatThrownBy(
                        () ->
                                jdbc.update(
                                        "UPDATE outreach_workflow_version SET definition=definition"
                                                + " WHERE version_id=?",
                                        w.publishedVersion()))
                .hasMessageContaining("immutable");
    }

    @Test
    void concurrentWorkersRestartAndResponseRaceCannotDuplicateOrResurrectTasks() throws Exception {
        saveAndPublish();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var futures = List.of(pool.submit(() -> retryTick()), pool.submit(() -> retryTick()));
            for (var future : futures) future.get(30, TimeUnit.SECONDS);
        }
        assertThat(own()).hasSize(2);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM outreach_workflow_dispatch WHERE"
                                        + " campaign_id=?",
                                Long.class,
                                campaign))
                .isEqualTo(2);
        // New persistence adapter instance demonstrates no process-memory progress is required.
        var restarted =
                new com.scrooge.crm.engagementoutreach.infrastructure.workflow.JdbcWorkflowStore(
                        jdbc,
                        new com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity() {
                            public String entity() {
                                return "sg";
                            }

                            public boolean integrated() {
                                return false;
                            }
                        });
        assertThat(restarted.runs(id)).hasSize(2);
        clock.advance(Duration.ofDays(8));
        var run = own().getFirst();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var tick = pool.submit(() -> retryTick());
            var reply = pool.submit(() -> runner.respond(MAYA, id, run.id()));
            tick.get(30, TimeUnit.SECONDS);
            reply.get(30, TimeUnit.SECONDS);
        }
        assertThat(own().stream().filter(r -> r.id().equals(run.id())))
                .singleElement()
                .satisfies(
                        r -> {
                            assertThat(r.state()).isEqualTo("RESPONDED");
                            assertThat(r.taskStatus()).isEqualTo("CANCELLED");
                        });
    }

    void retryTick() {
        for (int i = 0; i < 3; i++)
            try {
                runner.tick(MAYA, id);
                return;
            } catch (org.springframework.dao.ConcurrencyFailureException e) {
                if (i == 2) throw e;
            }
    }

    @Test
    void pauseStopConsentClosureOwnershipAndExpiry() {
        var w = saveAndPublish();
        workflows.control(MAYA, false, id, true, false);
        assertThat(runner.tick(MAYA, id)).isEmpty();
        workflows.control(MAYA, false, id, false, false);
        runner.tick(MAYA, id);
        jdbc.update(
                "INSERT INTO channel_suppression VALUES (?,'EMAIL','CLIENT_REQUEST',now(),NULL)",
                a);
        clock.advance(Duration.ofDays(8));
        runner.tick(MAYA, id);
        assertThat(own().stream().filter(r -> r.clientId().equals(a)))
                .singleElement()
                .satisfies(r -> assertThat(r.state()).isEqualTo("CANCELLED"));
        workflows.control(MAYA, false, id, true, true);
        var cannotResume = workflows.control(MAYA, false, id, false, false);
        assertThat(cannotResume.stopped()).isTrue();
        assertThat(cannotResume.paused()).isTrue();
        runner.tick(MAYA, id);
        assertThat(own()).noneMatch(r -> r.taskStatus().equals("OPEN"));
        assertThatThrownBy(
                        () -> workflows.publish(MAYA, false, id, store.get(id, false).revision()))
                .hasMessageContaining("Emergency-stopped");
    }

    @Test
    void closureReassignmentRetirementAndExpiryStopFutureWork() {
        saveAndPublish();
        runner.tick(MAYA, id);
        jdbc.update(
                "INSERT INTO client_closure(closure_id,client_id,reason,closed_by,closed_at) VALUES"
                        + " (?,?,'DO_NOT_CONTACT',?,now())",
                UUID.randomUUID(),
                a,
                MAYA);
        jdbc.update(
                "UPDATE client_profile_snapshot SET owning_agent_id=? WHERE client_id=?", BEN, b);
        clock.advance(Duration.ofDays(8));
        runner.tick(MAYA, id);
        assertThat(store.runs(id)).allMatch(r -> r.state().equals("CANCELLED"));
        assertThat(runner.history(MAYA, id)).noneMatch(r -> r.clientId().equals(b));
        jdbc.update("UPDATE campaign SET status='ENDED' WHERE campaign_id=?", campaign);
        assertThat(runner.tick(MAYA, id)).noneMatch(r -> r.taskStatus().equals("OPEN"));
    }

    @Test
    void expiryIsAbsoluteAndPausedTimeDoesNotExtendIt() {
        saveAndPublish();
        runner.tick(MAYA, id);
        workflows.control(MAYA, false, id, true, false);
        clock.advance(Duration.ofDays(46));
        workflows.control(MAYA, false, id, false, false);
        runner.tick(MAYA, id);
        assertThat(own()).hasSize(2).allMatch(r -> r.state().equals("CANCELLED"));
    }

    @Test
    void capturedEmailConsumesContactLimitsWithoutCompletingCallbacksOrFatigue() {
        saveAndPublish();
        UUID callbackAttempt = UUID.randomUUID(), callback = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO"
                    + " contact_attempt(attempt_id,client_id,agent_id,direction,channel,purpose,outcome,callback_at,occurred_at,recorded_at,recorded_by,idempotency_key,source)"
                    + " VALUES"
                    + " (?,?,?,'OUTBOUND','PHONE','RELATIONSHIP','CALLBACK_REQUESTED',now()-interval"
                    + " '1 day',now()-interval '2 days',now()-interval '2"
                    + " days',?,'synthetic-overdue-callback','AGENT')",
                callbackAttempt,
                a,
                MAYA,
                MAYA);
        jdbc.update(
                "INSERT INTO"
                    + " scheduled_callback(callback_id,client_id,agent_id,due_at,source_attempt_id,status)"
                    + " VALUES (?,?,?,now()-interval '1 day',?,'OPEN')",
                callback,
                a,
                MAYA,
                callbackAttempt);
        runner.tick(MAYA, id);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT status FROM scheduled_callback WHERE callback_id=?",
                                String.class,
                                callback))
                .isEqualTo("OPEN");
        assertThat(store.dispatches(a)).hasSize(1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT failed_attempts_since_dormant FROM engagement_state WHERE"
                                        + " client_id=?",
                                Integer.class,
                                a))
                .isZero();
        // A second campaign on the same day sees the reservation under the shared daily rule.
        UUID second = UUID.randomUUID(), otherWorkflow = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO campaign SELECT ?,legal_entity_id,'Other"
                    + " check-in',description,kind,product,status,start_date,end_date,attempt_cap,criteria,product_fit,control_share,created_by,created_at,updated_at,record_version"
                    + " FROM campaign WHERE campaign_id=?",
                second,
                campaign);
        var draft =
                workflows.save(
                        MAYA, false, otherWorkflow, second, WorkflowDefinition.standard(), 0);
        workflows.publish(MAYA, false, otherWorkflow, draft.revision());
        assertThat(
                        runner.preview(MAYA, second, WorkflowDefinition.standard()).stream()
                                .filter(p -> p.clientId().equals(a)))
                .singleElement()
                .satisfies(
                        p -> {
                            assertThat(p.included()).isFalse();
                            assertThat(p.reasons().toString()).contains("DAILY_LIMIT");
                        });
        assertThat(runner.tick(MAYA, otherWorkflow)).isEmpty();
    }

    @Test
    void permissionsAndNoGenerationSideEffectsThroughHttp() throws Exception {
        String definition =
                WorkflowDefinition.JSON.writeValueAsString(WorkflowDefinition.standard());
        var generated =
                mvc.post()
                        .uri("/api/v1/outreach/workflows/generate")
                        .header("Authorization", bearer(MAYA))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                "{\"instruction\":\""
                                        + com.scrooge.crm.engagementoutreach.infrastructure.workflow
                                                .WorkflowModelAdapter.EXAMPLE
                                        + "\"}")
                        .exchange();
        assertThat(generated.getResponse().getStatus()).isEqualTo(200);
        assertThat(store.list(MAYA).stream().filter(w -> w.campaignId().equals(campaign)))
                .isEmpty();
        for (String path : List.of("/preview", "/" + id + "/tick")) {
            var denied =
                    mvc.post()
                            .uri("/api/v1/outreach/workflows" + path)
                            .header("Authorization", bearer(NADIA))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(
                                    "{\"campaignId\":\""
                                            + campaign
                                            + "\",\"definition\":"
                                            + definition
                                            + "}")
                            .exchange();
            assertThat(denied.getResponse().getStatus()).isEqualTo(403);
        }
        saveAndPublish();
        assertThatThrownBy(() -> runner.tick(BEN, id)).hasMessageContaining("scope");
        assertThatThrownBy(
                        () ->
                                workflows.save(
                                        BEN, false, id, campaign, WorkflowDefinition.standard(), 1))
                .hasMessageContaining("scope");
    }

    WorkflowDefinition visual(boolean reminder, boolean call) {
        var standard = WorkflowDefinition.visualStandard();
        var steps = new ArrayList<WorkflowDefinition.Step>();
        steps.add(standard.steps().get(0));
        steps.add(standard.steps().get(1));
        if (reminder) {
            steps.add(
                    new WorkflowDefinition.Step(
                            "wait-reminder",
                            WorkflowDefinition.StepType.WAIT,
                            "Wait before reminder",
                            null,
                            3));
            steps.add(
                    new WorkflowDefinition.Step(
                            "email-reminder",
                            WorkflowDefinition.StepType.EMAIL,
                            "Reminder",
                            new WorkflowDefinition.Email(
                                    "A reminder, {firstName}",
                                    "Hello {firstName}, please contact {agentName}."),
                            null));
        }
        if (call) {
            steps.add(standard.steps().get(2));
            steps.add(standard.steps().get(3));
        }
        steps.add(standard.steps().get(4));
        return new WorkflowDefinition(6, steps).validate();
    }

    WorkflowStore.Workflow publishDefinition(WorkflowDefinition d) {
        var draft = workflows.save(MAYA, false, id, campaign, d, 0);
        return workflows.publish(MAYA, false, id, draft.revision());
    }

    @Test
    void visualEmailOnlyEndsWithoutWaitOrTaskAndReloadPreservesStructure() {
        var d = visual(false, false);
        publishDefinition(d);
        assertThat(store.get(id, false).draft()).isEqualTo(d);
        var runs = runner.tick(MAYA, id);
        assertThat(runs)
                .hasSize(2)
                .allMatch(r -> r.state().equals("COMPLETED") && r.taskStatus().equals("NONE"));
        assertThat(runs)
                .allMatch(
                        r ->
                                r.progress().stream().filter(p -> p.type().equals("EMAIL")).count()
                                        == 1);
        clock.advance(Duration.ofDays(10));
        runner.tick(MAYA, id);
        assertThat(store.dispatches(a)).hasSize(1);
    }

    @Test
    void visualReminderExecutesOnceAfterWaitAndReplyStopsLaterEmailAndTask() {
        var w = publishDefinition(visual(true, true));
        runner.tick(MAYA, id);
        var first = own().stream().filter(r -> r.clientId().equals(a)).findFirst().orElseThrow();
        runner.respond(MAYA, id, first.id());
        clock.advance(Duration.ofDays(5));
        runner.tick(MAYA, id);
        runner.tick(MAYA, id);
        assertThat(store.dispatches(a)).hasSize(1);
        assertThat(store.dispatches(b)).hasSize(2);
        var remaining =
                own().stream().filter(r -> r.clientId().equals(b)).findFirst().orElseThrow();
        assertThat(remaining.progress().stream().filter(p -> p.status().equals("CAPTURED")))
                .hasSize(2);
        assertThat(
                        remaining.progress().stream()
                                .filter(p -> p.messageId() != null)
                                .map(WorkflowStore.StepProgress::messageId)
                                .distinct())
                .hasSize(2);
        // Publishing a shorter visual definition does not truncate the running version.
        var saved = workflows.save(MAYA, false, id, campaign, visual(false, false), w.revision());
        workflows.publish(MAYA, false, id, saved.revision());
        clock.advance(Duration.ofDays(8));
        runner.tick(MAYA, id);
        runner.tick(MAYA, id);
        assertThat(own().stream().filter(r -> r.taskStatus().equals("OPEN")))
                .singleElement()
                .satisfies(
                        r -> {
                            assertThat(r.clientId()).isEqualTo(b);
                            assertThat(r.versionId()).isEqualTo(w.publishedVersion());
                        });
        assertThat(store.dispatches(b)).hasSize(2);
    }

    @Test
    void legacyVersionsAndRunningPayloadsRetainOriginalSemanticsAfterVisualPublication() {
        var old = publishDefinition(WorkflowDefinition.standard());
        runner.tick(MAYA, id);
        jdbc.update(
                "UPDATE outreach_workflow_run SET payload = payload - 'nextStep' - 'progress' -"
                    + " 'clientName' WHERE workflow_id=?",
                id);
        var run = own().getFirst();
        assertThat(run.progress()).isEmpty();
        var saved = workflows.save(MAYA, false, id, campaign, visual(false, false), old.revision());
        workflows.publish(MAYA, false, id, saved.revision());
        clock.advance(Duration.ofDays(8));
        runner.tick(MAYA, id);
        assertThat(own())
                .allMatch(
                        r ->
                                r.versionId().equals(old.publishedVersion())
                                        && r.taskStatus().equals("OPEN"));
        assertThat(store.version(old.publishedVersion()).definition().schemaVersion()).isEqualTo(1);
    }

    @Test
    void concurrentReminderWorkersAndResponseRaceRetainPerStepUniqueness() throws Exception {
        publishDefinition(visual(true, true));
        runner.tick(MAYA, id);
        clock.advance(Duration.ofDays(5));
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> retryTick());
            var second = pool.submit(() -> retryTick());
            first.get(30, TimeUnit.SECONDS);
            second.get(30, TimeUnit.SECONDS);
        }
        assertThat(store.dispatches(a)).hasSize(2);
        assertThat(store.dispatches(b)).hasSize(2);
        var runs = own();
        assertThat(runs)
                .allMatch(r -> r.state().equals("WAITING") && r.dueAt().isAfter(clock.instant()));
        var restarted =
                new com.scrooge.crm.engagementoutreach.infrastructure.workflow.JdbcWorkflowStore(
                        jdbc,
                        new com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity() {
                            public String entity() {
                                return "sg";
                            }

                            public boolean integrated() {
                                return false;
                            }
                        });
        assertThat(restarted.runs(id))
                .allMatch(
                        r -> r.progress().stream().filter(p -> p.messageId() != null).count() == 2);
        runner.respond(MAYA, id, runs.get(0).id());
        clock.advance(Duration.ofDays(8));
        try (var pool = Executors.newFixedThreadPool(2)) {
            var tick = pool.submit(() -> retryTick());
            var reply = pool.submit(() -> runner.respond(MAYA, id, runs.get(1).id()));
            tick.get(30, TimeUnit.SECONDS);
            reply.get(30, TimeUnit.SECONDS);
        }
        assertThat(own())
                .allMatch(r -> r.state().equals("RESPONDED") && r.taskStatus().equals("CANCELLED"));
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM outreach_workflow_dispatch WHERE"
                                    + " campaign_id=?",
                                Integer.class,
                                campaign))
                .isEqualTo(4);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM contact_attempt WHERE direction='OUTBOUND'",
                                Integer.class))
                .isZero();
    }
}
