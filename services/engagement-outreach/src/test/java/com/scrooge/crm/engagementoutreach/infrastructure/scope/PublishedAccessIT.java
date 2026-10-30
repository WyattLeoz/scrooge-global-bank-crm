package com.scrooge.crm.engagementoutreach.infrastructure.scope;

import com.scrooge.crm.engagementoutreach.support.Postgres17;

import static org.assertj.core.api.Assertions.*;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.*;
import com.scrooge.crm.engagementoutreach.domain.admin.*;
import com.scrooge.crm.engagementoutreach.domain.campaign.*;
import com.scrooge.crm.engagementoutreach.domain.scope.*;
import com.scrooge.crm.engagementoutreach.domain.snapshot.*;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import com.scrooge.crm.engagementoutreach.infrastructure.snapshot.*;
import com.scrooge.crm.engagementoutreach.infrastructure.scheduling.NightlyEvaluationJob;
import com.scrooge.crm.engagementoutreach.support.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Stream;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.*;
import org.springframework.http.MediaType;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;
import static org.mockito.Mockito.*;

@Testcontainers
@SpringBootTest(properties = "crm.outreach.mode=integrated")
@AutoConfigureMockMvc
@Import({TestJwt.Config.class, PublishedAccessIT.TimeConfig.class})
class PublishedAccessIT {
    @Container @ServiceConnection static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);
    static final Instant NOW = Instant.parse("2026-10-21T04:00:00Z");
    static final UUID CLIENT = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final String ENTITY = "entity-c-test";
    static final StubServer STUB = stub();
    static StubServer stub() { try { return new StubServer(); } catch (Exception e) { throw new IllegalStateException(e); } }
    @DynamicPropertySource static void settings(DynamicPropertyRegistry r) {
        r.add("crm.outreach.integration.user-management-base-url", STUB::baseUrl);
        r.add("crm.outreach.integration.client-management-base-url", STUB::baseUrl);
        r.add("crm.outreach.integration.token-uri", () -> STUB.baseUrl()+"/oauth2/token");
        r.add("crm.outreach.integration.client-id", () -> "machine-c-test");
        r.add("crm.outreach.integration.client-secret", () -> "synthetic-test-secret");
        r.add("crm.outreach.integration.legal-entity-id", () -> ENTITY);
        r.add("crm.outreach.integration.audit-key-id", () -> "synthetic-key");
        r.add("crm.outreach.integration.audit-key", () -> IntegrationFixtures.AUDIT_KEY);
    }
    @AfterAll static void close() { STUB.close(); }
    @TestConfiguration static class TimeConfig { @Bean @Primary TestClock testClock() { return new TestClock(); } }
    static class TestClock extends Clock {
        Instant time = NOW;
        long elapsedStarted;
        public Instant instant() { return elapsedStarted == 0 ? time : time.plusNanos(System.nanoTime()-elapsedStarted); }
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return this; }
    }
    @Autowired MockMvcTester mvc;
    @Autowired com.scrooge.crm.engagementoutreach.infrastructure.config.ModeProperties mode;
    @Autowired com.scrooge.crm.engagementoutreach.infrastructure.config.IntegrationProperties integration;
    @Autowired com.scrooge.crm.engagementoutreach.infrastructure.config.SnapshotSyncProperties sync;
    @Autowired com.scrooge.crm.engagementoutreach.infrastructure.event.EventDispatcher dispatcher;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired SnapshotCheckpoints checkpoints;
    @Autowired SnapshotPublisher publisher;
    @Autowired CampaignAdminService admin;
    @Autowired CampaignPreviewService preview;
    @Autowired com.scrooge.crm.engagementoutreach.domain.profile.ClientProfileService profiles;
    @Autowired com.scrooge.crm.engagementoutreach.domain.history.ClientHistoryService history;
    @Autowired com.scrooge.crm.engagementoutreach.domain.access.ClientAccessService access;
    @Autowired com.scrooge.crm.engagementoutreach.domain.client.ClientClosureRepository closures;
    @Autowired TestClock clock;
    @Autowired NightlyEvaluationJob nightly;
    @Autowired org.springframework.cache.CacheManager caches;
    @MockitoSpyBean PopulationPort population;
    UUID campaign;
    @BeforeEach void prepare() {
        clock.time = NOW; clock.elapsedStarted = 0;
        jdbc.execute("DROP TRIGGER IF EXISTS stage_c_slow_flush ON client_closure");
        jdbc.execute("DROP FUNCTION IF EXISTS stage_c_slow_flush()");
        jdbc.execute("""
            TRUNCATE outreach_workflow_dispatch,outreach_workflow_run,outreach_workflow_version,outreach_workflow, snapshot_sync_anomaly,snapshot_publication,snapshot_sync_page,snapshot_sync_client,snapshot_sync_run,
              shared_audit_envelope,event_delivery,domain_event,attempt_log_response,scheduled_callback,campaign_membership,
              contact_attempt,channel_suppression,client_closure,engagement_transition,engagement_state,campaign,
              client_profile_snapshot,scheduled_job_run
            """);
        publish(NOW, MAYA);
        campaign = admin.createWithCounts(NADIA, definition(), "initial").campaign().getCampaignId();
        admin.changeStatus(NADIA, campaign, CampaignStatus.ACTIVE);
        grant(NADIA, "ADMIN");
    }
    CampaignAdminService.Definition definition() {
        return new CampaignAdminService.Definition("Synthetic campaign", null, CampaignKind.LIFECYCLE, null,
                LocalDate.of(2020,1,1), null, 3, mapper.readTree("{\"all\":[{\"field\":\"ageYears\",\"op\":\"gte\",\"value\":18}]}"), mapper.readTree("[]"), java.math.BigDecimal.ZERO);
    }
    SnapshotCheckpoints.Run ready(Instant at, String owner) {
        var m = new SnapshotFeed.Manifest(1, UUID.randomUUID(), ENTITY, at, at.plusSeconds(86400), 1);
        var run = checkpoints.acceptManifest(checkpoints.startOrResume(ENTITY,"machine-c-test",clock.instant()),m,clock.instant());
        var f = new SnapshotFeed.Facts(CLIENT,ENTITY,owner,"Stage C Synthetic",LocalDate.of(1980,1,1),LocalDate.of(2026,9,1),"ACTIVE","APPROVED",List.of("Savings"),1,"0.0000");
        return checkpoints.stage(run,new SnapshotFeed.Page(1,m.snapshotId(),ENTITY,at,m.expiresAt(),1,List.of(f),null),100,clock.instant());
    }
    void publish(Instant at, String owner) { assertThat(publisher.publish(ready(at,owner).id())).isTrue(); }
    void grant(String user,String role) {
        STUB.answer("/internal/v1/authorization-checks",200,"""
            {"granted":true,"userId":"%s","role":"%s","accountStatus":"ACTIVE","denialReason":null,"checkedAt":"2026-10-21T04:00:00Z"}
            """.formatted(user,role));
    }
    MvcTestResult get(String path) {
        String user = path.equals("/campaigns") || path.startsWith("/me/") || path.equals("/queue")
                || (path.startsWith("/campaigns/") && !path.endsWith("/stats")) ? MAYA : NADIA;
        grant(user,user.equals(MAYA)?"AGENT":"ADMIN");
        return mvc.get().uri("/api/v1/outreach"+path).header("Authorization",bearer(user)).exchange();
    }
    MvcTestResult post(String path, String json) {
        return mvc.post().uri("/api/v1/outreach"+path).header("Authorization",bearer(NADIA)).header("Idempotency-Key","initial")
                .contentType(MediaType.APPLICATION_JSON).content(json).exchange();
    }
    String body() { return """
        {"name":"Synthetic campaign","kind":"LIFECYCLE","startDate":"2020-01-01","attemptCap":3,
         "criteria":{"all":[{"field":"ageYears","op":"gte","value":18}]},"productFit":[]}
        """; }
    static Stream<Arguments> matrix() {
        return Stream.of("list","detail","summary","queue","profile","history","timeline","stats","adminList","adminGet",
            "create","replay","editDraft","editPaused","editActive","activate","resume","pause","endActive","endPaused","samePause","sameEnd","preview")
            .flatMap(op -> Stream.of(-1L,3599L,3600L,3601L).map(age -> Arguments.of(op,age)));
    }
    void stateFor(String op) {
        String status = switch(op) { case "activate","editDraft" -> "DRAFT"; case "resume","endPaused","samePause","editPaused" -> "PAUSED"; case "sameEnd" -> "ENDED"; default -> "ACTIVE"; };
        jdbc.update("UPDATE campaign SET status = ?",status);
    }
    MvcTestResult operation(String op) {
        return switch(op) {
            case "list" -> get("/campaigns"); case "detail" -> get("/campaigns/"+campaign);
            case "summary" -> get("/me/summary"); case "queue" -> get("/queue");
            case "profile" -> { grant(MAYA,"AGENT"); yield mvc.get().uri("/api/v1/outreach/clients/"+CLIENT).header("Authorization",bearer(MAYA)).exchange(); }
            case "history","timeline" -> { grant(MAYA,"AGENT"); yield mvc.get().uri("/api/v1/outreach/clients/"+CLIENT+(op.equals("history")?"/attempts":"/timeline")).header("Authorization",bearer(MAYA)).exchange(); }
            case "stats" -> get("/campaigns/"+campaign+"/stats"); case "adminList" -> get("/admin/campaigns"); case "adminGet" -> get("/admin/campaigns/"+campaign);
            case "create" -> mvc.post().uri("/api/v1/outreach/campaigns").header("Authorization",bearer(NADIA)).header("Idempotency-Key","new").contentType(MediaType.APPLICATION_JSON).content(body()).exchange();
            case "replay" -> post("/campaigns",body());
            case "editDraft","editPaused","editActive" -> {
                long version=jdbc.queryForObject("SELECT record_version FROM campaign WHERE campaign_id=?",Long.class,campaign);
                yield mvc.put().uri("/api/v1/outreach/campaigns/"+campaign).header("Authorization",bearer(NADIA)).contentType(MediaType.APPLICATION_JSON)
                    .content(body().strip().replace("\"name\":", "\"recordVersion\":"+version+",\"name\":")).exchange();
            }
            case "preview" -> post("/campaigns/preview","{\"kind\":\"LIFECYCLE\",\"criteria\":{\"all\":[{\"field\":\"ageYears\",\"op\":\"gte\",\"value\":18}]},\"productFit\":[]}");
            default -> post("/campaigns/"+campaign+"/"+(op.equals("activate")||op.equals("resume")?"activate":op.equals("pause")||op.equals("samePause")?"pause":"end"),"");
        };
    }
    List<String> snapshot() {
        List<String> state=new ArrayList<>();
        for(String table:List.of("campaign","campaign_membership","client_profile_snapshot","engagement_state","engagement_transition","domain_event","event_delivery","contact_attempt","client_closure","scheduled_callback"))
            state.add(table+":"+jdbc.queryForObject("SELECT coalesce(jsonb_agg(j ORDER BY j::text)::text,'[]') FROM (SELECT to_jsonb(t) j FROM "+table+" t) x",String.class));
        return state;
    }
    @ParameterizedTest @MethodSource("matrix") void freshnessMatrix(String op,long age) {
        stateFor(op);
        if(age<0) jdbc.update("DELETE FROM snapshot_publication"); else clock.time=NOW.plusSeconds(age);
        var before=snapshot();
        var result=operation(op);
        if(age==3599) assertThat(result).hasStatus(op.equals("create")?201:200);
        else {
            assertThat(result).hasStatus(503).hasHeader("Retry-After","5");
            assertThat(result).bodyText().contains("client-facts-unavailable").doesNotContain("Stage C Synthetic","membershipCounts");
            assertThat(snapshot()).isEqualTo(before);
        }
    }
    @Test void configuredEntityCreateReplayAndAuditOutboxAgree() {
        var replay=admin.createWithCounts(NADIA,definition(),"initial");
        assertThat(replay.replayed()).isTrue(); assertThat(replay.campaign().getCampaignId()).isEqualTo(campaign);
        assertThat(replay.campaign().getLegalEntityId()).isEqualTo(ENTITY);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM campaign WHERE legal_entity_id<>?",Integer.class,ENTITY)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM domain_event WHERE event_type='CAMPAIGN_CHANGED'",Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM event_delivery",Integer.class)).isPositive();
        STUB.answer("/internal/v1/audit-events",503,"{}");
        dispatcher.dispatchOnce();
        assertThat(jdbc.queryForList("SELECT request_body FROM shared_audit_envelope",String.class)).isNotEmpty()
                .allSatisfy(envelope -> assertThat(mapper.readTree(envelope).path("legalEntityId").asText()).isEqualTo(ENTITY));
        assertThat(sync.enabled()).isFalse();
    }
    @ParameterizedTest @ValueSource(strings={"get","update","activate","pause","end","counts"})
    void foreignCampaignDeniesEvenWhenStaleAndDirectlyInvoked(String op) {
        jdbc.update("UPDATE campaign SET legal_entity_id='foreign'"); clock.time=NOW.plusSeconds(3600);
        var before=snapshot();
        assertThatThrownBy(() -> { switch(op) {
            case "get" -> admin.getWithCounts(campaign); case "update" -> admin.updateWithCounts(NADIA,campaign,definition(),1);
            case "counts" -> admin.membershipCounts(campaign);
            default -> admin.changeStatus(NADIA,campaign,op.equals("activate")?CampaignStatus.ACTIVE:op.equals("pause")?CampaignStatus.PAUSED:CampaignStatus.ENDED);
        } }).isInstanceOf(com.scrooge.crm.engagementoutreach.domain.queue.CampaignNotFoundException.class);
        assertThat(get("/admin/campaigns/"+campaign)).hasStatus(404);
        assertThat(snapshot()).isEqualTo(before);
    }
    @ParameterizedTest @ValueSource(strings={"create","editActive","activate","pause","endActive","samePause","sameEnd","adminGet"})
    void boundaryCrossingDuringCountsRollsBackEverything(String op) {
        stateFor(op); clock.time=NOW.plusSeconds(3599);
        var before=snapshot(); var cache=caches.getCache(CampaignCatalog.CACHE); cache.put("probe","unchanged");
        doAnswer(call -> { Object result=call.callRealMethod(); clock.time=NOW.plusSeconds(3600); return result; }).when(population).statusCounts(any());
        assertThat(operation(op)).hasStatus(503).hasHeader("Retry-After","5");
        assertThat(snapshot()).isEqualTo(before); assertThat(cache.get("probe").get()).isEqualTo("unchanged");
    }
    @Test void pauseLostResponseStaleRetryAndFreshRecoveryEmitNoDuplicateEvent() {
        admin.changeStatus(NADIA,campaign,CampaignStatus.PAUSED); var before=snapshot();
        clock.time=NOW.plusSeconds(3600);
        assertThatThrownBy(() -> admin.changeStatus(NADIA,campaign,CampaignStatus.PAUSED)).isInstanceOf(PublishedDataUnavailableException.class);
        assertThat(snapshot()).isEqualTo(before);
        publish(clock.instant(),MAYA);
        int events=jdbc.queryForObject("SELECT count(*) FROM domain_event",Integer.class);
        assertThat(admin.changeStatus(NADIA,campaign,CampaignStatus.PAUSED).changed()).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM domain_event",Integer.class)).isEqualTo(events);
    }
    @Test void nightlyDefersStaleThenResumesWithoutRenewingCaptureTime() {
        clock.time=NOW.plusSeconds(3600); var before=snapshot();
        assertThat(nightly.run().status().name()).isEqualTo("DEFERRED_STALE"); assertThat(snapshot()).isEqualTo(before);
        publish(clock.instant(),MAYA);
        assertThat(nightly.run().status().name()).isEqualTo("RAN");
        assertThat(jdbc.queryForObject("SELECT synced_at FROM client_profile_snapshot",java.time.OffsetDateTime.class).toInstant()).isEqualTo(clock.instant());
    }
    @Test void normalRoleAndLiveSessionDenialsPrecedeFreshness() {
        clock.time=NOW.plusSeconds(3600); grant(MAYA,"AGENT");
        assertThat(mvc.get().uri("/api/v1/outreach/admin/campaigns").header("Authorization",bearer(MAYA)).exchange()).hasStatus(403);
        STUB.answer("/internal/v1/authorization-checks",200,"""
            {"granted":false,"userId":"%s","role":"ADMIN","accountStatus":"ACTIVE","denialReason":"SESSION_TERMINATED","checkedAt":"2026-10-21T04:00:00Z"}
            """.formatted(NADIA));
        assertThat(mvc.get().uri("/api/v1/outreach/admin/campaigns").header("Authorization",bearer(NADIA)).exchange()).hasStatus(401);
    }
    @Test void foreignPopulationInjectedAfterStartupNeverEntersCountsQueuesPreviewHistoryOrRefresh() {
        UUID foreignClient=UUID.randomUUID(), foreignCampaign=UUID.randomUUID();
        jdbc.update("INSERT INTO client_profile_snapshot SELECT ?, 'foreign', owning_agent_id, 'Foreign Secret', date_of_birth, relationship_start,client_lifecycle,verification_status,account_types,active_account_count,total_initial_deposit,source,synced_at FROM client_profile_snapshot WHERE client_id=?",foreignClient,CLIENT);
        jdbc.update("INSERT INTO engagement_state SELECT ?,state,state_since,last_activity_at,last_successful_contact_at,last_attempt_at,failed_attempts_since_dormant,cooldown_until,computed_at,record_version FROM engagement_state WHERE client_id=?",foreignClient,CLIENT);
        jdbc.update("INSERT INTO campaign SELECT ?, 'foreign', 'Foreign Campaign',description,kind,product,status,start_date,end_date,attempt_cap,criteria,product_fit,control_share,created_by,created_at,updated_at,record_version FROM campaign WHERE campaign_id=?",foreignCampaign,campaign);
        jdbc.update("INSERT INTO campaign_membership SELECT campaign_id,?,owning_agent_id,status,status_reason,available_from,priority_score,priority_tier,reasons,outbound_attempts,first_eligible_at,evaluated_at FROM campaign_membership WHERE campaign_id=? AND client_id=?",foreignClient,campaign,CLIENT);
        jdbc.update("INSERT INTO campaign_membership SELECT ?,client_id,owning_agent_id,status,status_reason,available_from,priority_score,priority_tier,reasons,outbound_attempts,first_eligible_at,evaluated_at FROM campaign_membership WHERE campaign_id=? AND client_id=?",foreignCampaign,campaign,CLIENT);
        jdbc.update("""
            INSERT INTO contact_attempt(attempt_id,client_id,agent_id,campaign_id,direction,channel,purpose,outcome,occurred_at,recorded_at,recorded_by,idempotency_key,source)
            VALUES (?,?,?,?,'OUTBOUND','PHONE','CAMPAIGN','CONVERTED',?,?,?,'foreign-attempt','AGENT')
            """,UUID.randomUUID(),CLIENT,MAYA,foreignCampaign,java.time.OffsetDateTime.ofInstant(NOW,ZoneOffset.UTC),java.time.OffsetDateTime.ofInstant(NOW,ZoneOffset.UTC),MAYA);
        jdbc.update("""
            INSERT INTO scheduled_callback(callback_id,client_id,agent_id,campaign_id,due_at,source_attempt_id,status)
            SELECT ?,client_id,agent_id,campaign_id,?,attempt_id,'OPEN' FROM contact_attempt WHERE idempotency_key='foreign-attempt'
            """,UUID.randomUUID(),java.time.OffsetDateTime.ofInstant(NOW.plusSeconds(3600),ZoneOffset.UTC));
        assertThat(admin.allWithCounts()).hasSize(1);
        assertThat(admin.membershipCounts(campaign).values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(1);
        assertThat(preview.preview(definition().kind(),null,definition().criteria(),definition().productFit()).evaluated()).isEqualTo(1);
        for(String path:List.of("/campaigns","/campaigns/"+campaign,"/campaigns/"+campaign+"/queue","/queue","/me/summary","/campaigns/"+campaign+"/stats"))
            assertThat(get(path)).hasStatusOk().bodyText().doesNotContain("Foreign Secret","Foreign Campaign");
        grant(MAYA,"AGENT");
        assertThat(mvc.get().uri("/api/v1/outreach/clients/"+CLIENT+"/attempts").header("Authorization",bearer(MAYA)).exchange()).hasStatusOk().bodyText().doesNotContain("CONVERTED");
        var before=jdbc.queryForList("SELECT to_jsonb(m)::text FROM campaign_membership m WHERE client_id=? OR campaign_id=? ORDER BY client_id,campaign_id",String.class,foreignClient,foreignCampaign);
        nightly.run();
        assertThat(jdbc.queryForObject("SELECT status FROM campaign_membership WHERE campaign_id=? AND client_id=?",String.class,campaign,CLIENT)).isEqualTo("ELIGIBLE");
        assertThat(jdbc.queryForList("SELECT to_jsonb(m)::text FROM campaign_membership m WHERE client_id=? OR campaign_id=? ORDER BY client_id,campaign_id",String.class,foreignClient,foreignCampaign)).isEqualTo(before);
    }
    @Test void reassignmentRevokesOldReadsOnPublicationAndPreservesHistoricalActor() {
        grant(MAYA,"AGENT");
        STUB.answer("/internal/v1/client-access-decisions",200,"""
            {"allowed":false,"clientId":"%s","legalEntityId":"%s","action":"RECORD_OUTREACH","reason":"NOT_OWNED","checkedAt":"2026-10-21T04:00:00Z"}
            """.formatted(CLIENT,ENTITY));
        // Live ownership denies a write even while the previous owner can still read the published facts.
        assertThat(mvc.post().uri("/api/v1/outreach/clients/"+CLIENT+"/attempts").header("Authorization",bearer(MAYA)).header("Idempotency-Key","denied")
            .contentType(MediaType.APPLICATION_JSON).content("{\"direction\":\"INBOUND\",\"channel\":\"BRANCH\",\"purpose\":\"SERVICE\",\"outcome\":\"CONNECTED\"}").exchange()).hasStatus(404);
        assertThat(mvc.get().uri("/api/v1/outreach/clients/"+CLIENT).header("Authorization",bearer(MAYA)).exchange()).hasStatusOk();
        publish(NOW,BEN);
        assertThat(mvc.get().uri("/api/v1/outreach/clients/"+CLIENT).header("Authorization",bearer(MAYA)).exchange()).hasStatus(404);
        grant(BEN,"AGENT");
        assertThat(mvc.get().uri("/api/v1/outreach/clients/"+CLIENT).header("Authorization",bearer(BEN)).exchange()).hasStatusOk();
        assertThat(jdbc.queryForObject("SELECT owning_agent_id FROM campaign_membership WHERE client_id=? AND campaign_id=?",String.class,CLIENT,campaign)).isEqualTo(BEN);
    }
    @Test void campaignCountAssemblyAndPublicationUseOneCoherentGeneration() throws Exception {
        var ready=ready(NOW,BEN); var entered=new CountDownLatch(1); var release=new CountDownLatch(1);
        doAnswer(call -> { entered.countDown(); assertThat(release.await(10,TimeUnit.SECONDS)).isTrue(); return call.callRealMethod(); }).when(population).statusCounts(campaign);
        try(var executor=Executors.newVirtualThreadPerTaskExecutor()) {
            var reading=executor.submit(() -> admin.getWithCounts(campaign));
            assertThat(entered.await(10,TimeUnit.SECONDS)).isTrue();
            var publishing=executor.submit(() -> publisher.publish(ready.id()));
            try {
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
                while(jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE locktype='advisory' AND NOT granted",Integer.class)==0) {
                    assertThat(System.nanoTime()).isLessThan(deadline); Thread.sleep(10);
                }
                assertThat(jdbc.queryForObject("SELECT owning_agent_id FROM client_profile_snapshot WHERE client_id=?",String.class,CLIENT)).isEqualTo(MAYA);
                assertThat(publishing.isDone()).isFalse();
            } finally { release.countDown(); }
            assertThat(reading.get(10,TimeUnit.SECONDS).membershipCounts().values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(1);
            assertThat(publishing.get(10,TimeUnit.SECONDS)).isTrue();
        }
        assertThat(jdbc.queryForObject("SELECT owning_agent_id FROM client_profile_snapshot WHERE client_id=?",String.class,CLIENT)).isEqualTo(BEN);
    }

    @ParameterizedTest @ValueSource(strings={"demo","client","campaign","publication"})
    void inconsistentExistingDatabaseFailsIntegratedStartupWithoutRewritingRows(String kind) {
        switch(kind) {
            case "demo" -> jdbc.update("UPDATE client_profile_snapshot SET source='DEMO_SEED'");
            case "client" -> jdbc.update("UPDATE client_profile_snapshot SET legal_entity_id='foreign'");
            case "campaign" -> jdbc.update("UPDATE campaign SET legal_entity_id='foreign'");
            default -> jdbc.update("UPDATE snapshot_publication SET caller_id='another-machine'");
        }
        var before=snapshot();
        new org.springframework.boot.test.context.runner.ApplicationContextRunner()
            .withBean(com.scrooge.crm.engagementoutreach.infrastructure.config.ModeProperties.class,()->mode)
            .withBean(com.scrooge.crm.engagementoutreach.infrastructure.config.IntegrationProperties.class,()->integration)
            .withBean(SnapshotCheckpoints.class,()->checkpoints)
            .withUserConfiguration(ConfiguredOutreachEntity.class)
            .run(context -> { assertThat(context).hasFailed(); assertThat(context.getStartupFailure()).hasMessageContaining("owner reconciliation required"); });
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test void conversionAndActorSurviveReassignmentAndRepeatedFreshPublication() {
        var d=definition();
        var sales=admin.createWithCounts(NADIA,new CampaignAdminService.Definition("Synthetic sales",null,CampaignKind.SALES,Product.CHECKING_ACCOUNT,
            d.startDate(),LocalDate.of(2027,1,1),3,d.criteria(),d.productFit(),d.controlShare()),"sales").campaign().getCampaignId();
        admin.changeStatus(NADIA,sales,CampaignStatus.ACTIVE);
        grant(MAYA,"AGENT");
        STUB.answer("/internal/v1/client-access-decisions",200,"""
            {"allowed":true,"clientId":"%s","legalEntityId":"%s","action":"RECORD_OUTREACH","checkedAt":"2026-10-21T04:00:00Z"}
            """.formatted(CLIENT,ENTITY));
        assertThat(mvc.post().uri("/api/v1/outreach/clients/"+CLIENT+"/attempts").header("Authorization",bearer(MAYA)).header("Idempotency-Key","conversion")
            .contentType(MediaType.APPLICATION_JSON).content("""
                {"direction":"INBOUND","channel":"BRANCH","purpose":"CAMPAIGN","campaignId":"%s","outcome":"CONVERTED","notes":"Synthetic history retained"}
                """.formatted(sales)).exchange()).hasStatus(201);
        var history=jdbc.queryForList("SELECT to_jsonb(a)::text FROM contact_attempt a ORDER BY attempt_id",String.class);
        publish(NOW,BEN);
        assertThat(jdbc.queryForObject("SELECT status FROM campaign_membership WHERE campaign_id=? AND client_id=?",String.class,sales,CLIENT)).isEqualTo("CONVERTED");
        int events=jdbc.queryForObject("SELECT count(*) FROM domain_event",Integer.class);
        publish(NOW,BEN);
        assertThat(jdbc.queryForList("SELECT to_jsonb(a)::text FROM contact_attempt a ORDER BY attempt_id",String.class)).isEqualTo(history);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM domain_event",Integer.class)).isEqualTo(events);
    }

    static Stream<Arguments> writes() {
        return Stream.of("attempt","close","reopen","callback").flatMap(op -> Stream.of(-1L,3599L,3600L,3601L).map(age -> Arguments.of(op,age)));
    }
    @ParameterizedTest @MethodSource("writes") void clientWritesRequireFreshFactsBeforeAnyEffects(String op,long age) {
        UUID closure=UUID.randomUUID(), callback=UUID.randomUUID();
        if(op.equals("reopen")) jdbc.update("INSERT INTO client_closure(closure_id,client_id,reason,closed_by,closed_at) VALUES (?,?,'DECEASED',?,?)",closure,CLIENT,NADIA,java.time.OffsetDateTime.ofInstant(NOW,ZoneOffset.UTC));
        if(op.equals("callback")) {
            UUID attempt=UUID.randomUUID();
            jdbc.update("""
                INSERT INTO contact_attempt(attempt_id,client_id,agent_id,direction,channel,purpose,outcome,callback_at,occurred_at,recorded_at,recorded_by,idempotency_key,source)
                VALUES (?, ?, ?, 'OUTBOUND','PHONE','RELATIONSHIP','CALLBACK_REQUESTED',?,?,?,?,'callback-fixture','AGENT')
                """,attempt,CLIENT,MAYA,java.time.OffsetDateTime.ofInstant(NOW.plusSeconds(7200),ZoneOffset.UTC),java.time.OffsetDateTime.ofInstant(NOW,ZoneOffset.UTC),java.time.OffsetDateTime.ofInstant(NOW,ZoneOffset.UTC),MAYA);
            jdbc.update("INSERT INTO scheduled_callback(callback_id,client_id,agent_id,due_at,source_attempt_id,status) VALUES (?,?,?,?,?,'OPEN')",callback,CLIENT,MAYA,java.time.OffsetDateTime.ofInstant(NOW.plusSeconds(7200),ZoneOffset.UTC),attempt);
        }
        STUB.answer("/internal/v1/client-access-decisions",200,"""
            {"allowed":true,"clientId":"%s","legalEntityId":"%s","action":"RECORD_OUTREACH","checkedAt":"2026-10-21T04:00:00Z"}
            """.formatted(CLIENT,ENTITY));
        if(age<0) jdbc.update("DELETE FROM snapshot_publication"); else clock.time=NOW.plusSeconds(age);
        var before=snapshot(); MvcTestResult result;
        if(op.equals("attempt")||op.equals("callback")) {
            grant(MAYA,"AGENT");
            if(op.equals("attempt")) result=mvc.post().uri("/api/v1/outreach/clients/"+CLIENT+"/attempts").header("Authorization",bearer(MAYA)).header("Idempotency-Key","write-freshness")
                .contentType(MediaType.APPLICATION_JSON).content("{\"direction\":\"INBOUND\",\"channel\":\"BRANCH\",\"purpose\":\"SERVICE\",\"outcome\":\"CONNECTED\"}").exchange();
            else result=mvc.delete().uri("/api/v1/outreach/callbacks/"+callback).header("Authorization",bearer(MAYA)).exchange();
        } else result=post("/clients/"+CLIENT+"/closures"+(op.equals("reopen")?"/"+closure+"/reopen":""),op.equals("reopen")?"{\"reason\":\"Synthetic correction\"}":"{\"reason\":\"DECEASED\"}");
        if(age==3599) assertThat(result).hasStatus(op.equals("attempt")||op.equals("close")?201:op.equals("callback")?204:200);
        else { assertThat(result).hasStatus(503).hasHeader("Retry-After","5"); assertThat(snapshot()).isEqualTo(before); }
    }

    @ParameterizedTest @ValueSource(booleans={false,true})
    void legacyCampaignCreationKeysReplayExistingIdsOnlyInConfiguredEntity(boolean foreign) {
        UUID legacy=UUID.nameUUIDFromBytes(("campaign:"+NADIA+":legacy").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        jdbc.update("INSERT INTO campaign SELECT ?, ?, 'Legacy draft',description,kind,product,'DRAFT',start_date,end_date,attempt_cap,criteria,product_fit,control_share,created_by,created_at,updated_at,record_version FROM campaign WHERE campaign_id=?",legacy,foreign?"foreign":ENTITY,campaign);
        var before=snapshot();
        if(foreign) assertThatThrownBy(() -> admin.createWithCounts(NADIA,definition(),"legacy")).isInstanceOf(com.scrooge.crm.engagementoutreach.domain.queue.CampaignNotFoundException.class);
        else {
            var replay=admin.createWithCounts(NADIA,definition(),"legacy");
            assertThat(replay.replayed()).isTrue(); assertThat(replay.campaign().getCampaignId()).isEqualTo(legacy);
        }
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test void slowPendingOrmFlushCrossingCutoffRollsBackCreationAndOutbox() {
        var before=snapshot();
        jdbc.execute("CREATE FUNCTION stage_c_slow_flush() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN PERFORM pg_sleep(1.3); RETURN NEW; END $$");
        jdbc.execute("CREATE TRIGGER stage_c_slow_flush BEFORE INSERT ON client_closure FOR EACH ROW EXECUTE FUNCTION stage_c_slow_flush()");
        doAnswer(call -> {
            Object counts=call.callRealMethod();
            closures.save(new com.scrooge.crm.engagementoutreach.domain.client.ClientClosure(UUID.randomUUID(),CLIENT,
                com.scrooge.crm.engagementoutreach.domain.client.ClosureReason.DECEASED,NADIA,clock.instant(),null));
            return counts;
        }).when(population).statusCounts(any());
        clock.time=NOW.plusSeconds(3599); clock.elapsedStarted=System.nanoTime();
        assertThatThrownBy(() -> admin.createWithCounts(NADIA,definition(),"flush-crossing"))
            .isInstanceOf(PublishedDataUnavailableException.class);
        assertThat(snapshot()).isEqualTo(before);
    }

    SnapshotCheckpoints.Run stageDeletion(boolean explicit) {
        var at=clock.instant();
        var m=new SnapshotFeed.Manifest(1,UUID.randomUUID(),ENTITY,at,at.plusSeconds(86400),explicit?1:0);
        var run=checkpoints.acceptManifest(checkpoints.startOrResume(ENTITY,"machine-c-test",at),m,at);
        var facts=new SnapshotFeed.Facts(CLIENT,ENTITY,MAYA,"Stage C Synthetic",LocalDate.of(1980,1,1),LocalDate.of(2026,9,1),
            "DELETED","APPROVED",List.of("Savings"),1,"0.0000");
        return checkpoints.stage(run,new SnapshotFeed.Page(1,m.snapshotId(),ENTITY,at,m.expiresAt(),m.totalClients(),explicit?List.of(facts):List.of(),null),100,at);
    }
    void assertAgentClientReads(boolean allowed) throws Exception {
        grant(MAYA,"AGENT");
        for(String suffix:List.of("","/attempts","/timeline")) {
            var response=mvc.get().uri("/api/v1/outreach/clients/"+CLIENT+suffix).header("Authorization",bearer(MAYA)).exchange();
            assertThat(response).hasStatus(allowed?200:404);
            if(!allowed) {
                var body=mapper.readTree(response.getResponse().getContentAsString());
                assertThat(body.path("code").asText()).isEqualTo("client-not-found");
                assertThat(body.path("detail").asText()).isEqualTo("No such client");
                assertThat(response).bodyText().doesNotContain("Stage C Synthetic","Retained synthetic history","DELETED");
            }
        }
        // Service calls exercise the same boundary without a controller. The raw access target
        // separately proves deletion denial is also in the domain guard, not only its advisor.
        com.scrooge.crm.engagementoutreach.domain.access.ClientAccessService rawAccess=
            org.springframework.test.util.AopTestUtils.getUltimateTargetObject(access);
        List<org.assertj.core.api.ThrowableAssert.ThrowingCallable> reads=List.of(
            () -> profiles.profile(MAYA,CLIENT),
            () -> history.attempts(MAYA,CLIENT,com.scrooge.crm.engagementoutreach.domain.history.AttemptFilter.none(),org.springframework.data.domain.PageRequest.of(0,20)),
            () -> history.timeline(MAYA,CLIENT,EnumSet.allOf(com.scrooge.crm.engagementoutreach.domain.history.TimelineType.class),org.springframework.data.domain.PageRequest.of(0,20)),
            () -> access.requireOwnedForRead(MAYA,CLIENT),
            () -> rawAccess.requireOwnedForRead(MAYA,CLIENT));
        for(var read:reads) {
            if(allowed) assertThatCode(read).doesNotThrowAnyException();
            else assertThatThrownBy(read).isInstanceOf(com.scrooge.crm.engagementoutreach.domain.access.ClientNotFoundException.class);
        }
    }
    Map<String,List<String>> retainedClientRecords() {
        Map<String,List<String>> records=new LinkedHashMap<>();
        for(String table:List.of("contact_attempt","engagement_transition","client_closure","domain_event","event_delivery","shared_audit_envelope"))
            records.put(table,jdbc.queryForList("SELECT to_jsonb(t)::text FROM "+table+" t ORDER BY to_jsonb(t)::text",String.class));
        return records;
    }
    @ParameterizedTest @ValueSource(booleans={true,false})
    void deletionPublicationRevokesReadsWithoutDeletingRetainedRecords(boolean explicit) throws Exception {
        grant(MAYA,"AGENT");
        STUB.answer("/internal/v1/client-access-decisions",200,"""
            {"allowed":true,"clientId":"%s","legalEntityId":"%s","action":"RECORD_OUTREACH","checkedAt":"2026-10-21T04:00:00Z"}
            """.formatted(CLIENT,ENTITY));
        assertThat(mvc.post().uri("/api/v1/outreach/clients/"+CLIENT+"/attempts").header("Authorization",bearer(MAYA)).header("Idempotency-Key","retained-deletion-history")
            .contentType(MediaType.APPLICATION_JSON).content("""
                {"direction":"INBOUND","channel":"BRANCH","purpose":"SERVICE","outcome":"DO_NOT_CONTACT","notes":"Retained synthetic history"}
                """).exchange()).hasStatus(201);
        STUB.answer("/internal/v1/audit-events",503,"{}"); dispatcher.dispatchOnce();
        var retained=retainedClientRecords();
        assertThat(retained.get("contact_attempt")).hasSize(1);
        assertThat(retained.get("client_closure")).hasSize(1);
        assertThat(retained.get("domain_event")).isNotEmpty();
        assertThat(retained.get("shared_audit_envelope")).isNotEmpty();
        // A DNC closure/closed engagement alone does not revoke profile or history reads.
        assertAgentClientReads(true);
        clock.time=NOW.plusSeconds(900);
        var staged=stageDeletion(explicit);
        // Neither an explicit deleted fact nor a completed staged omission revokes access yet.
        assertAgentClientReads(true);
        assertThat(jdbc.queryForObject("SELECT client_lifecycle FROM client_profile_snapshot WHERE client_id=?",String.class,CLIENT)).isEqualTo("ACTIVE");
        assertThat(publisher.publish(staged.id())).isTrue();
        assertAgentClientReads(false);
        for(int generation=2;generation<=3;generation++) {
            clock.time=NOW.plusSeconds(generation*900L);
            assertThat(publisher.publish(stageDeletion(explicit).id())).isTrue();
            assertAgentClientReads(false);
        }
        assertThat(jdbc.queryForObject("SELECT client_lifecycle FROM client_profile_snapshot WHERE client_id=?",String.class,CLIENT)).isEqualTo("DELETED");
        // Verify storage separately from endpoint access; preserve original records byte-for-byte
        // while allowing publication to append legitimate new business events/transitions.
        retained.forEach((table,rows) -> assertThat(retainedClientRecords().get(table)).containsAll(rows));
        assertThat(jdbc.queryForObject("SELECT notes FROM contact_attempt WHERE client_id=?",String.class,CLIENT)).isEqualTo("Retained synthetic history");
        assertThat(jdbc.queryForObject("SELECT reason FROM client_closure WHERE client_id=? AND reopened_at IS NULL",String.class,CLIENT)).isEqualTo("DO_NOT_CONTACT");
        // Deleted remains inaccessible before stale/no-generation handling, just like a missing
        // or other owner's client; human authentication and role gates still run first.
        clock.time=clock.time.plusSeconds(3600); assertAgentClientReads(false);
        jdbc.update("DELETE FROM snapshot_publication"); assertAgentClientReads(false);
        var missing=mvc.get().uri("/api/v1/outreach/clients/"+UUID.randomUUID()).header("Authorization",bearer(MAYA)).exchange();
        assertThat(missing).hasStatus(404).bodyText().contains("client-not-found","No such client");
        grant(NADIA,"ADMIN");
        assertThat(mvc.get().uri("/api/v1/outreach/clients/"+CLIENT).header("Authorization",bearer(NADIA)).exchange()).hasStatus(403);
        assertThat(mvc.get().uri("/api/v1/outreach/clients/"+CLIENT).exchange()).hasStatus(401);
    }

}
