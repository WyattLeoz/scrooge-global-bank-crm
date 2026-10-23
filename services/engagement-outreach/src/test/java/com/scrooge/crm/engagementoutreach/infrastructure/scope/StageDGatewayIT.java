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
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/** Opt-in browser acceptance: real services/gateway, isolated databases and explicit local identity stand-ins. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"crm.outreach.mode=integrated", "logging.level.org.springframework=INFO"})
@org.junit.jupiter.api.condition.EnabledIfSystemProperty(named="outreach.gateway.acceptance", matches="true")
@Import(StageDGatewayIT.Tokens.class)
class StageDGatewayIT {
    @Container @ServiceConnection static final PostgreSQLContainer OUTREACH = isolatedDatabase();
    @Container static final PostgreSQLContainer SOURCE = isolatedDatabase();
    static PostgreSQLContainer isolatedDatabase() {
        return new PostgreSQLContainer(Postgres17.IMAGE).withLabel("com.scrooge.fixture","stage-d-gateway")
            .withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                new com.github.dockerjava.api.model.PortBinding(
                    com.github.dockerjava.api.model.Ports.Binding.bindIpAndPort("127.0.0.1",0),
                    new com.github.dockerjava.api.model.ExposedPort(5432))));
    }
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
    static final int CONTROL_PORT = port();
    static final String CONTROL_KEY = UUID.randomUUID().toString();
    static final boolean INTERACTIVE = Boolean.getBoolean("outreach.gateway.interactive");
    final Map<String,String> manualOwners = new ConcurrentHashMap<>();
    final Set<String> manualDeleted = ConcurrentHashMap.newKeySet();
    static StageDGatewayIT active;
    @org.springframework.boot.test.web.server.LocalServerPort int outreachPort;
    static Process source;
    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods=false)
    static class Tokens {
        @org.springframework.context.annotation.Bean @org.springframework.context.annotation.Primary
        org.springframework.security.oauth2.jwt.JwtDecoder decoder(com.scrooge.crm.engagementoutreach.infrastructure.config.SecurityProperties properties) throws Exception {
            var decoder=org.springframework.security.oauth2.jwt.NimbusJwtDecoder.withPublicKey(KEY.toRSAPublicKey()).build();
            decoder.setJwtValidator(com.scrooge.crm.engagementoutreach.infrastructure.security.SecurityConfig.tokenValidator(properties));
            return decoder;
        }
    }
    static Path logs;
    @Autowired SnapshotCheckpoints checkpoints;
    @Autowired SnapshotPublisher publisher;
    @Autowired IntegrationClients clients;
    @Autowired IntegrationProperties properties;
    @Autowired BusinessCalendar calendar;
    @Autowired SnapshotSyncProperties defaultSync;
    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate jdbc;
    @DynamicPropertySource static void configure(DynamicPropertyRegistry r) {
        r.add("server.address",()->"127.0.0.1");
        r.add("crm.outreach.security.issuer-uri",()->"https://cognito-idp.us-east-1.amazonaws.com/us-east-1_TESTPOOL");
        r.add("crm.outreach.security.allowed-client-ids",()->"fixture-human");
        r.add("crm.outreach.integration.user-management-base-url",()->ISSUER);
        r.add("crm.outreach.integration.client-management-base-url",()->SOURCE_URL);
        r.add("crm.outreach.integration.token-uri",()->ISSUER+"/oauth2/token");
        r.add("crm.outreach.integration.client-id",()->MACHINE);
        r.add("crm.outreach.integration.client-secret",()->"synthetic-http-secret");
        r.add("crm.outreach.integration.legal-entity-id",()->ENTITY);
        r.add("crm.outreach.integration.audit-key-id",()->"synthetic-key");
        r.add("crm.outreach.integration.audit-key",()->IntegrationFixtures.AUDIT_KEY);
    }
    static RSAKey key() { try { return new RSAKeyGenerator(2048).keyID("stage-d-throwaway").generate(); } catch(Exception e) { throw new IllegalStateException(e); } }
    static int port() { try(var socket=new java.net.ServerSocket(0,0,java.net.InetAddress.getLoopbackAddress())) { return socket.getLocalPort(); } catch(Exception e) { throw new IllegalStateException(e); } }
    static HttpServer identity() {
        try {
            var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0); server.setExecutor(EXECUTOR);
            server.createContext("/", exchange -> {
                String path=exchange.getRequestURI().getPath(), response; int status=200;
                String request=new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
                if(path.startsWith("/fixture/")) {
                    if(!"POST".equals(exchange.getRequestMethod()) || !CONTROL_KEY.equals(exchange.getRequestHeaders().getFirst("X-Fixture-Key"))) { status=403; response="{}"; }
                    else {
                        try { response=active.control(path, request); }
                        catch(Exception failure) { failure.printStackTrace(); status=500; response="{}"; }
                    }
                } else if(path.equals("/api/v1/me")) {
                    try {
                        var jwt=SignedJWT.parse(exchange.getRequestHeaders().getFirst("Authorization").substring(7));
                        if(!jwt.verify(new com.nimbusds.jose.crypto.RSASSAVerifier(KEY.toRSAPublicKey()))) throw new IllegalArgumentException();
                        String subject=jwt.getJWTClaimsSet().getSubject();
                        response=JSON.writeValueAsString(Map.of("id",subject,"firstName",subject.equals(NADIA)?"Nadia":subject.equals(BEN)?"Ben":"Maya","lastName","Synthetic","email","stage-d@example.test","role",subject.equals(NADIA)?"ADMIN":"AGENT","status","ACTIVE","createdAt","2026-01-01T00:00:00Z","onboardingCompletedAt","2026-01-01T00:00:00Z"));
                    } catch(Exception denied) { status=401; response="{}"; }
                } else if(path.equals("/api/v1/me/logout")) { response="{}";
                } else if(path.equals("/jwks")) response=new JWKSet(KEY.toPublicJWK()).toString();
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
        Postgres17.requireVersion(OUTREACH,"gateway-outreach");
        Postgres17.requireVersion(SOURCE,"gateway-client-management");
        logs=Files.createTempDirectory("outreach-real-source-");
        Path root=Path.of("../..").toAbsolutePath().normalize(), cp=logs.resolve("classpath.txt");
        var build=new ProcessBuilder("mvn","-q","-pl","services/client-management","-DskipTests","test-compile","dependency:build-classpath","-Dmdep.outputFile="+cp)
            .directory(root.toFile()).redirectErrorStream(true).redirectOutput(logs.resolve("build.log").toFile()).start();
        assertThat(build.waitFor(120,TimeUnit.SECONDS)).as("Client Management fixture build, see %s",logs).isTrue();
        assertThat(build.exitValue()).as("Client Management fixture build, see %s",logs).isZero();
        String classpath=root.resolve("services/client-management/target/test-classes")+java.io.File.pathSeparator
            +root.resolve("services/client-management/target/classes")+java.io.File.pathSeparator+Files.readString(cp).strip();
        var args=new ArrayList<>(List.of(Path.of(System.getProperty("java.home"),"bin/java").toString(),"-Xmx384m","-cp",classpath,
            "com.scrooge.crm.clientmanagement.infrastructure.cognito.OutreachHttpFixtureApplication","--spring.profiles.active=test","--server.address=127.0.0.1","--server.port="+SOURCE_PORT,
            "--spring.datasource.url="+SOURCE.getJdbcUrl(),"--spring.datasource.username="+SOURCE.getUsername(),"--spring.datasource.password="+SOURCE.getPassword(),
            "--fixture.control-port="+CONTROL_PORT,"--fixture.control-key="+CONTROL_KEY,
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
        return sourceAs(MAYA,method,path,json,expected);
    }
    static tools.jackson.databind.JsonNode sourceAs(String subject,String method,String path,String json,int expected) throws Exception {
        var request=HttpRequest.newBuilder(URI.create(SOURCE_URL+path)).timeout(Duration.ofSeconds(5))
            .header("Authorization","Bearer "+token("fixture-human",subject,"client-management/clients.read client-management/clients.write accounts.read accounts.write"))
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
    String control(String path,String body) throws Exception {
        var input=body.isBlank()?JSON.createObjectNode():JSON.readTree(body);
        return switch(path) {
            case "/fixture/token" -> {
                String subject=input.path("subject").asText();
                if(!List.of(MAYA,BEN,NADIA).contains(subject)) throw new IllegalArgumentException("Unknown fixture persona");
                yield JSON.writeValueAsString(Map.of("accessToken", token("fixture-human",subject,
                    "engagement-outreach/outreach.read engagement-outreach/outreach.write client-management/clients.read client-management/clients.write accounts.read accounts.write")));
            }
            case "/fixture/sync" -> { allowNextRun(); yield JSON.writeValueAsString(Map.of("result",synchronize())); }
            case "/fixture/stale" -> {
                var manifest=JSON.readValue(jdbc.queryForObject("SELECT manifest::text FROM snapshot_publication",String.class),SnapshotFeed.Manifest.class);
                Instant captured=calendar.now().minusSeconds(7200);
                jdbc.update("UPDATE snapshot_publication SET manifest=?::jsonb",JSON.writeValueAsString(new SnapshotFeed.Manifest(manifest.schemaVersion(),manifest.snapshotId(),manifest.legalEntityId(),captured,captured.plusSeconds(86400),manifest.totalClients())));
                yield "{}";
            }
            case "/fixture/reassign" -> {
                if(INTERACTIVE && (!manualOwners.containsKey(input.path("clientId").asText()) || !List.of(MAYA,BEN).contains(input.path("owner").asText())))
                    throw new IllegalArgumentException("Only seeded fixture clients and agents are permitted");
                var response=HTTP.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+CONTROL_PORT+"/reassign"))
                    .header("X-Fixture-Key",CONTROL_KEY).POST(HttpRequest.BodyPublishers.ofString(body)).build(),HttpResponse.BodyHandlers.ofString());
                assertThat(response.statusCode()).isEqualTo(200);
                if(INTERACTIVE) manualOwners.put(input.path("clientId").asText(),input.path("owner").asText());
                yield "{}";
            }
            case "/fixture/delete" -> {
                if(!INTERACTIVE) throw new IllegalArgumentException("Interactive fixture only");
                String id=input.path("clientId").asText(), owner=manualOwners.get(id);
                if(owner==null) throw new IllegalArgumentException("Only seeded fixture clients are permitted");
                if(manualDeleted.contains(id)) yield "{\"alreadyDeleted\":true}";
                sourceAs(owner,"DELETE","/api/v1/clients/"+UUID.fromString(id),"",204);
                manualDeleted.add(id);
                yield "{}";
            }
            case "/fixture/status" -> {
                if(!INTERACTIVE) throw new IllegalArgumentException("Interactive fixture only");
                yield JSON.writeValueAsString(Map.of("defaultSyncEnabled",defaultSync.enabled(),
                    "publication",jdbc.queryForList("SELECT manifest::text,published_at::text FROM snapshot_publication"),
                    "facts",jdbc.queryForList("SELECT client_id::text,owning_agent_id,client_lifecycle FROM client_profile_snapshot ORDER BY client_id"),
                    "retainedAttempts",jdbc.queryForObject("SELECT count(*) FROM contact_attempt",Integer.class)));
            }
            default -> throw new IllegalArgumentException("Unknown test control");
        };
    }
    @Test void frontendThroughGatewayWithRealServices() throws Exception {
        active=this;
        assertThat(defaultSync.enabled()).as("Default background synchronization remains disabled").isFalse();
        var ids=new ArrayList<String>();
        for(int i=0;i<2;i++) {
            var created=source("POST","/api/v1/clients",JSON.writeValueAsString(Map.ofEntries(
                Map.entry("firstName","StageD"),Map.entry("lastName",i==0?"Reassigned":"Deleted"),Map.entry("dateOfBirth","1980-01-01"),Map.entry("gender","Female"),
                Map.entry("email","stage-d-"+i+"@example.test"),Map.entry("phoneNumber","+658100001"+i),Map.entry("address","Synthetic test address"),
                Map.entry("city","Singapore"),Map.entry("state","Singapore"),Map.entry("country","Singapore"),Map.entry("postalCode","018983"))),201);
            String id=created.path("clientId").asText(); ids.add(id); manualOwners.put(id,MAYA);
            source("POST","/api/v1/clients/"+id+"/verification-reviews","""
                {"profileVersion":0,"reviewMethod":"IN_PERSON","evidenceReference":"STAGE-D-SYNTHETIC-MANUAL-REVIEW-%s",
                 "result":"PASSED","reasonCode":"MANUAL_REVIEW_PASSED","identityEvidenceReviewed":true,"nameMatches":true,"dateOfBirthMatches":true,"attested":true}
                """.formatted(i),201);
        }
        assertThat(synchronize()).isEqualTo("PUBLISHED");
        Path root=Path.of("../..").toAbsolutePath().normalize();
        var builder=new ProcessBuilder("node",INTERACTIVE?"scripts/outreach-manual-fixture.mjs":"scripts/verify-outreach-integrated-gateway.mjs").directory(root.resolve("frontend").toFile())
            .redirectErrorStream(true).redirectOutput(logs.resolve(INTERACTIVE?"manual.log":"browser.log").toFile());
        var env=builder.environment(); env.put("STAGE_D_IDENTITY",ISSUER); env.put("STAGE_D_OUTREACH","http://127.0.0.1:"+outreachPort);
        env.put("STAGE_D_SOURCE",SOURCE_URL); env.put("STAGE_D_KEY",CONTROL_KEY); env.put("STAGE_D_CLIENTS",String.join(",",ids));
        env.put("STAGE_D_AGENTS",String.join(",",MAYA,BEN,NADIA));
        Process browser=builder.start();
        try {
            if(INTERACTIVE) {
                System.out.println("Interactive Stage D fixture starting; logs="+logs+"; connection file=target/stage-d-manual/connection.json");
                assertThat(browser.waitFor()).as("Interactive fixture, logs: %s",logs).isZero();
                return; // Keep seeded data intact; automated destructive acceptance is a separate mode.
            }
            assertThat(browser.waitFor(240,TimeUnit.SECONDS)).as("Stage D browser timeout").isTrue(); assertThat(browser.exitValue()).as("Browser evidence/logs: %s",logs).isZero();
        }
        finally { if(browser.isAlive()) browser.destroyForcibly(); }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM contact_attempt",Integer.class)).isEqualTo(2);
        UUID deleted=UUID.fromString(ids.get(1));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM contact_attempt WHERE client_id=?",Integer.class,deleted)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM client_closure WHERE client_id=?",Integer.class,deleted)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM domain_event WHERE client_id=?",Integer.class,deleted)).isGreaterThan(0);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM client_profile_snapshot WHERE client_lifecycle='DELETED'",Integer.class)).isEqualTo(1);
        assertThat(TOKEN_SCOPES).contains("client-management/outreach-facts.read");
    }
}
