package com.scrooge.crm.engagementoutreach.infrastructure.scope;

import com.scrooge.crm.engagementoutreach.support.Postgres17;

import static org.assertj.core.api.Assertions.*;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.*;
import com.scrooge.crm.engagementoutreach.domain.snapshot.SnapshotFeed;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import com.scrooge.crm.engagementoutreach.infrastructure.config.*;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.IntegrationClients;
import com.scrooge.crm.engagementoutreach.infrastructure.snapshot.*;
import com.scrooge.crm.engagementoutreach.support.*;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.*;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.http.MediaType;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/** Required HTTP fixture: a separate real Client Management process, its own DB and signed machine tokens. */
@Testcontainers
@SpringBootTest(properties = "crm.outreach.mode=integrated")
@AutoConfigureMockMvc
@Import(TestJwt.Config.class)
class RealClientManagementHttpIT {
    @Container @ServiceConnection static final PostgreSQLContainer OUTREACH = new PostgreSQLContainer(Postgres17.IMAGE);
    @Container static final PostgreSQLContainer SOURCE = new PostgreSQLContainer(Postgres17.IMAGE);
    static final String ENTITY = "http-fixture-entity", MACHINE = "real-http-outreach";
    static final JsonMapper JSON = JsonMapper.builder().findAndAddModules().build();
    static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    static final RSAKey KEY = key();
    static final ExecutorService EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();
    static final HttpServer IDENTITY = identity();
    static final int SOURCE_PORT = port();
    static final String SOURCE_URL = "http://127.0.0.1:"+SOURCE_PORT;
    static final String ISSUER = "http://127.0.0.1:"+IDENTITY.getAddress().getPort();
    static final List<String> TOKEN_SCOPES = new CopyOnWriteArrayList<>();
    static Process source;
    static Path logs;
    @Autowired SnapshotCheckpoints checkpoints;
    @Autowired SnapshotPublisher publisher;
    @Autowired IntegrationClients clients;
    @Autowired IntegrationProperties properties;
    @Autowired BusinessCalendar calendar;
    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvcTester mvc;
    @DynamicPropertySource static void configure(DynamicPropertyRegistry r) {
        r.add("crm.outreach.integration.user-management-base-url",()->ISSUER);
        r.add("crm.outreach.integration.client-management-base-url",()->SOURCE_URL);
        r.add("crm.outreach.integration.token-uri",()->ISSUER+"/oauth2/token");
        r.add("crm.outreach.integration.client-id",()->MACHINE);
        r.add("crm.outreach.integration.client-secret",()->"synthetic-http-secret");
        r.add("crm.outreach.integration.legal-entity-id",()->ENTITY);
        r.add("crm.outreach.integration.audit-key-id",()->"synthetic-key");
        r.add("crm.outreach.integration.audit-key",()->IntegrationFixtures.AUDIT_KEY);
    }
    static RSAKey key() { try { return new RSAKeyGenerator(2048).keyID("stage-c-throwaway").generate(); } catch(Exception e) { throw new IllegalStateException(e); } }
    static int port() { try(var socket=new java.net.ServerSocket(0,0,java.net.InetAddress.getLoopbackAddress())) { return socket.getLocalPort(); } catch(Exception e) { throw new IllegalStateException(e); } }
    static HttpServer identity() {
        try {
            var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0); server.setExecutor(EXECUTOR);
            server.createContext("/", exchange -> {
                String path=exchange.getRequestURI().getPath(), response; int status=200;
                String request=new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
                if(path.equals("/jwks")) response=new JWKSet(KEY.toPublicJWK()).toString();
                else if(path.equals("/oauth2/token")) {
                    String scope=Arrays.stream(request.split("&")).filter(v->v.startsWith("scope=")).map(v->URLDecoder.decode(v.substring(6),StandardCharsets.UTF_8)).findFirst().orElse("");
                    TOKEN_SCOPES.add(scope);
                    String basic=exchange.getRequestHeaders().getFirst("Authorization");
                    String caller=new String(Base64.getDecoder().decode(basic.substring(6)),StandardCharsets.UTF_8).split(":",2)[0];
                    response=JSON.writeValueAsString(Map.of("access_token", token(caller,null,scope),"token_type","Bearer","expires_in",3600));
                } else if(path.equals("/internal/v1/authorization-checks")) {
                    String subject=JSON.readTree(request).path("subject").asText();
                    response=JSON.writeValueAsString(Map.of("granted",true,"userId",subject,"role",subject.equals(NADIA)?"ADMIN":"AGENT","accountStatus","ACTIVE","checkedAt",Instant.now().toString()));
                } else { response="{}"; status=404; }
                byte[] bytes=response.getBytes(StandardCharsets.UTF_8); exchange.getResponseHeaders().set("Content-Type","application/json");
                exchange.sendResponseHeaders(status,bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
            }); server.start(); return server;
        } catch(Exception e) { throw new IllegalStateException(e); }
    }
    static String token(String client,String subject,String scope) {
        try {
            Instant now=Instant.now();
            var builder=new JWTClaimsSet.Builder().issuer("https://cognito-idp.us-east-1.amazonaws.com/us-east-1_TESTPOOL").claim("client_id",client).claim("token_use","access").claim("scope",scope)
                .issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(3600))).jwtID(UUID.randomUUID().toString());
            if(subject!=null) builder.subject(subject).claim("origin_jti",UUID.randomUUID().toString()).claim("auth_time",now.getEpochSecond());
            var jwt=new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY.getKeyID()).build(),builder.build());
            jwt.sign(new RSASSASigner(KEY)); return jwt.serialize();
        } catch(Exception e) { throw new IllegalStateException(e); }
    }
    @BeforeAll static void startRealSource() throws Exception {
        Postgres17.requireVersion(OUTREACH,"real-http-outreach");
        Postgres17.requireVersion(SOURCE,"real-http-client-management");
        logs=Files.createTempDirectory("outreach-real-source-");
        Path root=Path.of("../..").toAbsolutePath().normalize(), cp=logs.resolve("classpath.txt");
        var build=new ProcessBuilder("mvn","-q","-pl","services/client-management","-DskipTests","test-compile","dependency:build-classpath","-Dmdep.outputFile="+cp)
            .directory(root.toFile()).redirectErrorStream(true).redirectOutput(logs.resolve("build.log").toFile()).start();
        assertThat(build.waitFor(120,TimeUnit.SECONDS)).as("Client Management fixture build, see %s",logs).isTrue();
        assertThat(build.exitValue()).as("Client Management fixture build, see %s",logs).isZero();
        String classpath=root.resolve("services/client-management/target/test-classes")+java.io.File.pathSeparator
            +root.resolve("services/client-management/target/classes")+java.io.File.pathSeparator+Files.readString(cp).strip();
        var args=new ArrayList<>(List.of(Path.of(System.getProperty("java.home"),"bin/java").toString(),"-Xmx384m","-cp",classpath,
            "com.scrooge.crm.clientmanagement.infrastructure.cognito.OutreachHttpFixtureApplication","--spring.profiles.active=test","--server.port="+SOURCE_PORT,
            "--spring.datasource.url="+SOURCE.getJdbcUrl(),"--spring.datasource.username="+SOURCE.getUsername(),"--spring.datasource.password="+SOURCE.getPassword(),
            "--fixture.public-key="+Base64.getEncoder().encodeToString(KEY.toRSAPublicKey().getEncoded()),"--crm.cognito.allowed-client-ids=fixture-human",
            "--crm.cognito.outreach-client-id="+MACHINE,"--crm.user-management.base-url="+ISSUER,
            "--spring.security.oauth2.client.provider.user-management-cognito.token-uri="+ISSUER+"/oauth2/token"));
        for(String setting:List.of("crm.user-management","crm.core-banking","crm.account-migration","crm.client.account-audit.dispatcher","crm.client.transaction-read-audit.dispatcher","crm.client.import-audit.dispatcher")) args.add("--"+setting+".legal-entity-id="+ENTITY);
        source=new ProcessBuilder(args).directory(root.toFile()).redirectErrorStream(true).redirectOutput(logs.resolve("source.log").toFile()).start();
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(60);
        while(System.nanoTime()<deadline && source.isAlive()) {
            try { if(HTTP.send(HttpRequest.newBuilder(URI.create(SOURCE_URL+"/actuator/health/readiness")).timeout(Duration.ofSeconds(2)).GET().build(),HttpResponse.BodyHandlers.ofString()).statusCode()==200) return; }
            catch(Exception starting) { } Thread.sleep(100);
        }
        throw new AssertionError("Real Client Management did not become ready; logs="+logs);
    }
    @AfterAll static void close() throws Exception {
        if(source!=null) { source.destroy(); if(!source.waitFor(10,TimeUnit.SECONDS)) source.destroyForcibly(); }
        IDENTITY.stop(0); EXECUTOR.shutdownNow();
    }
    static tools.jackson.databind.JsonNode source(String method,String path,String json,int expected) throws Exception {
        var request=HttpRequest.newBuilder(URI.create(SOURCE_URL+path)).timeout(Duration.ofSeconds(5))
            .header("Authorization","Bearer "+token("fixture-human",MAYA,"client-management/clients.read client-management/clients.write accounts.read accounts.write"))
            .header("X-CRM-User-Initiated","true").header("Idempotency-Key",UUID.randomUUID().toString()).header("Content-Type","application/json")
            .method(method,HttpRequest.BodyPublishers.ofString(json)).build();
        var response=HTTP.send(request,HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("%s %s: %s",method,path,response.body()).isEqualTo(expected);
        return response.body().isBlank()?JSON.nullNode():JSON.readTree(response.body());
    }
    String synchronize() {
        var unused=new SimpleMeterRegistry();
        try {
            var job=new SnapshotSyncJob(dataSource,checkpoints,publisher,()->new HttpSnapshotFeed(clients,JSON),new ModeProperties(OutreachMode.INTEGRATED),
                new SnapshotSyncProperties(true),properties,calendar,unused);
            try { return job.runOnce(); } finally { job.close(); }
        } finally { unused.close(); }
    }
    void allowNextRun() { jdbc.update("UPDATE snapshot_publication SET published_at = published_at - interval '16 minutes'"); }
    void assertClientReadStatus(UUID id,int expected) {
        for(String suffix:List.of("","/attempts","/timeline")) {
            var result=mvc.get().uri("/api/v1/outreach/clients/"+id+suffix).header("Authorization",bearer(MAYA)).exchange();
            assertThat(result).hasStatus(expected);
            if(expected==404) assertThat(result).bodyText().contains("client-not-found").doesNotContain("StageC Synthetic");
        }
    }
    @Test void actualSourceApiMachineAuthAccountFactsAndOutreachHistoryRoundTrip() throws Exception {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM client_profile_snapshot",Integer.class)).isZero();
        var created=source("POST","/api/v1/clients","""
            {"firstName":"StageC","lastName":"Synthetic","dateOfBirth":"1980-01-01","gender":"Female",
             "email":"stage-c-fixture@example.test","phoneNumber":"+6581000001","address":"Synthetic test address",
             "city":"Singapore","state":"Singapore","country":"Singapore","postalCode":"018983"}
            """,201);
        UUID id=UUID.fromString(created.path("clientId").asText());
        source("POST","/api/v1/clients/"+id+"/verification-reviews","""
            {"profileVersion":0,"reviewMethod":"IN_PERSON","evidenceReference":"STAGE-C-SYNTHETIC-MANUAL-REVIEW",
             "result":"PASSED","reasonCode":"MANUAL_REVIEW_PASSED","identityEvidenceReviewed":true,"nameMatches":true,"dateOfBirthMatches":true,"attested":true}
            """,201);
        List<String> accounts=new ArrayList<>();
        for(String[] item:List.of(new String[]{"Savings","Active","10000.0000"},new String[]{"Checking","Dormant","2500.5000"},new String[]{"Business","Inactive","0.0000"})) {
            var account=source("POST","/api/v1/accounts",JSON.writeValueAsString(Map.of("clientId",id,"accountType",item[0],"accountStatus",item[1],"openingDate",LocalDate.now().toString(),"initialDeposit",new java.math.BigDecimal(item[2]),"currency","SGD","branchId","fixture")),201);
            accounts.add(account.path("accountId").asText());
        }
        assertThat(synchronize()).isEqualTo("PUBLISHED");
        assertThat(TOKEN_SCOPES).contains("client-management/outreach-facts.read");
        var facts=jdbc.queryForMap("SELECT active_account_count,total_initial_deposit::text,account_types::text,legal_entity_id,owning_agent_id FROM client_profile_snapshot WHERE client_id=?",id);
        assertThat(facts.get("active_account_count")).isEqualTo(3); assertThat(facts.get("total_initial_deposit")).isEqualTo("12500.5000");
        assertThat(facts.get("account_types").toString()).contains("Savings","Checking","Business"); assertThat(facts.get("legal_entity_id")).isEqualTo(ENTITY);
        assertThat(facts.get("owning_agent_id")).isEqualTo(MAYA);
        assertThat(mvc.get().uri("/api/v1/outreach/clients/"+id).header("Authorization",bearer(MAYA)).exchange()).hasStatusOk();
        assertThat(mvc.post().uri("/api/v1/outreach/clients/"+id+"/attempts").header("Authorization",bearer(MAYA)).header("Idempotency-Key","real-http-contact")
            .contentType(MediaType.APPLICATION_JSON).content("{\"direction\":\"INBOUND\",\"channel\":\"BRANCH\",\"purpose\":\"SERVICE\",\"outcome\":\"CONNECTED\"}").exchange()).hasStatus(201);
        source("DELETE","/api/v1/accounts/"+accounts.get(1),"",204); allowNextRun(); assertThat(synchronize()).isEqualTo("PUBLISHED");
        assertThat(jdbc.queryForObject("SELECT total_initial_deposit::text FROM client_profile_snapshot WHERE client_id=?",String.class,id)).isEqualTo("10000.0000");
        assertThat(jdbc.queryForObject("SELECT active_account_count FROM client_profile_snapshot WHERE client_id=?",Integer.class,id)).isEqualTo(2);
        source("DELETE","/api/v1/accounts/"+accounts.get(0),"",204); allowNextRun(); assertThat(synchronize()).isEqualTo("PUBLISHED");
        assertThat(jdbc.queryForObject("SELECT total_initial_deposit::text FROM client_profile_snapshot WHERE client_id=?",String.class,id)).isEqualTo("0.0000");
        assertThat(jdbc.queryForObject("SELECT active_account_count FROM client_profile_snapshot WHERE client_id=?",Integer.class,id)).isEqualTo(1);
        source("DELETE","/api/v1/accounts/"+accounts.get(2),"",204);
        // Preserve the existing source reservation/deletion guard. Its normal lease expires;
        // do not edit source rows, bypass the guard or change account behavior for this fixture.
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(70);
        while(true) {
            var deletion=HTTP.send(HttpRequest.newBuilder(URI.create(SOURCE_URL+"/api/v1/clients/"+id)).timeout(Duration.ofSeconds(5))
                .header("Authorization","Bearer "+token("fixture-human",MAYA,"client-management/clients.write"))
                .header("X-CRM-User-Initiated","true").DELETE().build(),HttpResponse.BodyHandlers.ofString());
            if(deletion.statusCode()==204) break;
            assertThat(deletion.statusCode()).as("Source deletion lease: %s",deletion.body()).isEqualTo(409);
            assertThat(System.nanoTime()).as("Source lease must expire without bypass").isLessThan(deadline); Thread.sleep(500);
        }
        assertClientReadStatus(id,200); // Source deletion alone has not published the local tombstone.
        allowNextRun(); assertThat(synchronize()).isEqualTo("PUBLISHED");
        assertClientReadStatus(id,404);
        assertThat(jdbc.queryForObject("SELECT client_lifecycle FROM client_profile_snapshot WHERE client_id=?",String.class,id)).isEqualTo("DELETED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM contact_attempt WHERE client_id=?",Integer.class,id)).isEqualTo(1);
        int events=jdbc.queryForObject("SELECT count(*) FROM domain_event",Integer.class);
        allowNextRun(); assertThat(synchronize()).isEqualTo("PUBLISHED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM domain_event",Integer.class)).isEqualTo(events);
        assertClientReadStatus(id,404);
    }
}
