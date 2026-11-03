package com.scrooge.crm.clientmanagement.integration;

import com.scrooge.crm.clientmanagement.support.TestClients;
import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.domain.client.SingaporeRegionPolicy;
import com.scrooge.crm.clientmanagement.domain.security.ClientAccessAction;
import com.scrooge.crm.clientmanagement.infrastructure.cognito.OutreachTestTokens;
import com.scrooge.crm.clientmanagement.infrastructure.config.CognitoProperties;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The Outreach machine identity asks over HTTP, with a signed token and the production filter chain,
 * whether the requesting Agent may record or read outreach for a client stored in PostgreSQL.
 */
@SpringBootTest(properties = "crm.cognito.outreach-client-id=" + OutreachTestTokens.MACHINE)
@AutoConfigureMockMvc
@Import(OutreachClientAccessDecisionIT.TokenConfig.class)
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
@ExtendWith(OutputCaptureExtension.class)
class OutreachClientAccessDecisionIT {

    private static final String ENTITY = "SG-TEST-ENTITY";
    private static final String INTERNAL_SCOPE = "client-management/internal.access";

    @TestConfiguration
    static class TokenConfig {
        @Bean
        @Primary
        JwtDecoder outreachTestDecoder(CognitoProperties properties) throws Exception {
            return OutreachTestTokens.decoder(properties);
        }
    }

    @Autowired MockMvcTester mvc;
    @Autowired ClientRepository clients;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;

    @ParameterizedTest
    @EnumSource(value = ClientAccessAction.class, names = {"RECORD_OUTREACH", "READ_OUTREACH_HISTORY"})
    void outreachGetsTheOwningAgentsDecisionWithoutClientDetails(ClientAccessAction action, CapturedOutput output)
            throws Exception {
        String email = "decision-" + UUID.randomUUID() + "@example.com";
        String phone = "+658" + ThreadLocalRandom.current().nextInt(1_000_000, 9_999_999);
        Client client = client("agent-owner", email, phone);
        UUID clientId = client.clientId().value();
        String machine = OutreachTestTokens.machineToken(INTERNAL_SCOPE);
        long auditRows = auditRows();

        JsonNode owner = decision(decide(machine, clientId, "agent-owner", ENTITY, action), clientId, action);
        assertThat(owner.path("allowed").asBoolean()).isTrue();
        assertThat(owner.path("reason").isString()).isFalse();

        JsonNode otherAgent = decision(decide(machine, clientId, "agent-other", ENTITY, action), clientId, action);
        assertThat(otherAgent.path("allowed").asBoolean()).isFalse();
        assertThat(otherAgent.path("reason").asString()).isEqualTo("CLIENT_UNAVAILABLE");

        assertThat(decide(machine, clientId, "agent-owner", "SG-OTHER-ENTITY", action)).hasStatus(HttpStatus.FORBIDDEN);

        jdbc.update("UPDATE client SET lifecycle = 'DELETED', deleted_at = now() WHERE record_id = ?", client.recordId());
        JsonNode deleted = decision(decide(machine, clientId, "agent-owner", ENTITY, action), clientId, action);
        assertThat(deleted.path("allowed").asBoolean()).isFalse();
        assertThat(deleted.path("reason").asString()).isEqualTo("CLIENT_UNAVAILABLE");

        // Like recording outreach, a decision writes no audit record and logs no client details.
        assertThat(auditRows()).isEqualTo(auditRows);
        assertThat(output).doesNotContain(email, phone, "Decisionfirst", "Decisionlast");
    }

    @ParameterizedTest
    @EnumSource(value = ClientAccessAction.class, names = {"RECORD_OUTREACH", "READ_OUTREACH_HISTORY"})
    void otherInternalCallersCannotAskForOutreachActions(ClientAccessAction action) throws Exception {
        UUID clientId = client("agent-owner", "caller-" + UUID.randomUUID() + "@example.com",
                "+659" + ThreadLocalRandom.current().nextInt(1_000_000, 9_999_999)).clientId().value();
        String caller = OutreachTestTokens.callerToken("test-frontend-client", INTERNAL_SCOPE);

        assertThat(decide(caller, clientId, "agent-owner", ENTITY, ClientAccessAction.READ_ACCOUNTS)).hasStatusOk();
        assertThat(decide(caller, clientId, "agent-owner", ENTITY, action)).hasStatus(HttpStatus.FORBIDDEN);
    }

    private JsonNode decision(MvcTestResult result, UUID clientId, ClientAccessAction action) throws Exception {
        assertThat(result).hasStatusOk();
        String body = result.getResponse().getContentAsString();
        assertThat(body).doesNotContain("Decisionfirst", "Decisionlast", "example.com", "+65");
        JsonNode json = mapper.readTree(body);
        assertThat(json.propertyNames()).isSubsetOf("allowed", "clientId", "legalEntityId", "action", "reason", "checkedAt");
        assertThat(json.path("clientId").asString()).isEqualTo(clientId.toString());
        assertThat(json.path("legalEntityId").asString()).isEqualTo(ENTITY);
        assertThat(json.path("action").asString()).isEqualTo(action.name());
        assertThat(json.path("checkedAt").isString()).isTrue();
        return json;
    }

    private MvcTestResult decide(String token, UUID clientId, String actor, String entity, ClientAccessAction action) {
        return mvc.post().uri("/internal/v1/client-access-decisions")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"clientId":"%s","requestingActorId":"%s","legalEntityId":"%s","action":"%s"}
                        """.formatted(clientId, actor, entity, action))
                .exchange();
    }

    private long auditRows() {
        return jdbc.queryForObject("SELECT (SELECT count(*) FROM audit_event) + (SELECT count(*) FROM audit_outbox)"
                + " + (SELECT count(*) FROM authorization_audit_event)", Long.class);
    }

    private Client client(String agent, String email, String phone) {
        PostalAddress address = new SingaporeRegionPolicy("Singapore", "Singapore").validate(new PostalAddress(
                "1 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018989"));
        ClientProfile profile = new ClientProfile(PersonName.of("Decisionfirst", "firstName"),
                PersonName.of("Decisionlast", "lastName"), LocalDate.of(1990, 1, 1), Gender.FEMALE,
                new EmailAddress(email), new PhoneNumber(phone), address);
        return clients.saveAndFlush(TestClients.create(ClientId.generate(), ENTITY, agent, profile,
                Instant.parse("2026-09-15T20:00:00Z")));
    }
}
