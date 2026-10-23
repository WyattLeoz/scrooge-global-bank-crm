package com.scrooge.crm.clientmanagement.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The frozen Account contract: the account routes' behaviour as it was when accounts moved from the
 * former Account service into Client Management, held unchanged so a change to it is deliberate.
 */
public abstract class AbstractAccountFrozenContractBehavior {

    private static final String CORRELATION_ID = "contract-correlation";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final JsonNode FIXTURE = loadFixture();
    protected static final UUID CLIENT_ID = UUID.fromString("f47ac10b-58cc-4372-a567-0e02b2c3d479");
    protected static final UUID ACCOUNT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    protected static final Instant NOW = Instant.parse("2026-10-09T00:00:00Z");

    protected abstract MockMvcTester mvc();

    protected abstract void arrangeCreateSuccess();

    protected abstract void arrangeReadSuccess();

    protected abstract void arrangeCreateFailures();

    protected abstract void arrangeGetNotFound();

    protected abstract void arrangeListFailures();

    protected abstract void arrangeDeleteFailures();

    protected abstract void assertReplayUsedSameIdempotencyKey(String key);

    @Test
    void frozenCreateResponseAndIdempotentReplayAreEquivalent() {
        arrangeCreateSuccess();

        MvcTestResult first = post("frozen-replay").exchange();
        MvcTestResult replay = post("frozen-replay").exchange();

        assertCreatedAccount(first);
        assertCreatedAccount(replay);
        assertReplayUsedSameIdempotencyKey("frozen-replay");
    }

    @Test
    void frozenReadListAndDeleteResponsesAreEquivalent() {
        arrangeReadSuccess();

        MvcTestResult get = mvc().get().uri("/api/v1/accounts/" + ACCOUNT_ID)
            .header("Authorization", "Synthetic test").header("X-Correlation-ID", CORRELATION_ID)
            .with(readToken()).exchange();
        assertThat(get).hasStatusOk();
        assertThat(get).hasContentType(MediaType.APPLICATION_JSON);
        assertJson(get, FIXTURE.get("accountResponse"));

        MvcTestResult list = mvc().get().uri("/api/v1/clients/" + CLIENT_ID + "/accounts")
            .header("Authorization", "Synthetic test").header("X-Correlation-ID", CORRELATION_ID)
            .with(readToken()).exchange();
        assertThat(list).hasStatusOk();
        assertThat(list).hasContentType(MediaType.APPLICATION_JSON);
        assertJson(list, FIXTURE.get("accountPage"));

        MvcTestResult delete = delete("frozen-delete").exchange();
        assertThat(delete).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(delete.getResponse().getContentAsByteArray()).isEmpty();
    }

    @Test
    void frozenCreateErrorSurfaceIsEquivalent() {
        assertProblem(mvc().post().uri("/api/v1/accounts").header("X-Correlation-ID", CORRELATION_ID)
            .contentType(MediaType.APPLICATION_JSON).content(canonicalCreateBody()).exchange(),
            HttpStatus.UNAUTHORIZED, "unauthorized");
        assertProblem(post("forbidden").with(readToken()).exchange(), HttpStatus.FORBIDDEN, "forbidden");
        assertProblem(mvc().post().uri("/api/v1/accounts").header("Authorization", "Synthetic test")
            .header("X-Correlation-ID", CORRELATION_ID)
            .header("Idempotency-Key", "invalid").contentType(MediaType.APPLICATION_JSON)
            .content("{}").with(writeToken()).exchange(), HttpStatus.BAD_REQUEST, "invalid");

        arrangeCreateFailures();
        assertProblem(post("not-found").exchange(), HttpStatus.NOT_FOUND, "createNotFound");
        assertProblem(post("conflict").exchange(), HttpStatus.CONFLICT, "conflict");
        assertProblem(post("unavailable").exchange(), HttpStatus.SERVICE_UNAVAILABLE, "createUnavailable");
    }

    @Test
    void frozenReadAndDeleteErrorSurfaceIsEquivalent() {
        arrangeGetNotFound();
        assertProblem(mvc().get().uri("/api/v1/accounts/" + ACCOUNT_ID)
            .header("Authorization", "Synthetic test").header("X-Correlation-ID", CORRELATION_ID)
            .with(readToken()).exchange(),
            HttpStatus.NOT_FOUND, "accountNotFound");

        arrangeListFailures();
        assertProblem(list().exchange(), HttpStatus.NOT_FOUND, "clientNotFound");
        assertProblem(list().exchange(), HttpStatus.SERVICE_UNAVAILABLE, "listUnavailable");

        arrangeDeleteFailures();
        assertProblem(delete("not-found").exchange(), HttpStatus.NOT_FOUND, "accountNotFound");
        assertProblem(delete("unavailable").exchange(), HttpStatus.SERVICE_UNAVAILABLE, "deleteUnavailable");
    }

    private MockMvcTester.MockMvcRequestBuilder post(String key) {
        return mvc().post().uri("/api/v1/accounts")
            .header("Authorization", "Synthetic test")
            .header("X-Correlation-ID", CORRELATION_ID)
            .header("Idempotency-Key", key)
            .contentType(MediaType.APPLICATION_JSON)
            .content(canonicalCreateBody())
            .with(writeToken());
    }

    private MockMvcTester.MockMvcRequestBuilder list() {
        return mvc().get().uri("/api/v1/clients/" + CLIENT_ID + "/accounts")
            .header("Authorization", "Synthetic test").header("X-Correlation-ID", CORRELATION_ID)
            .with(readToken());
    }

    private MockMvcTester.MockMvcRequestBuilder delete(String key) {
        return mvc().delete().uri("/api/v1/accounts/" + ACCOUNT_ID)
            .header("Authorization", "Synthetic test")
            .header("X-Correlation-ID", CORRELATION_ID)
            .header("Idempotency-Key", key)
            .with(writeToken());
    }

    private void assertCreatedAccount(MvcTestResult result) {
        assertThat(result).hasStatus(HttpStatus.CREATED);
        assertThat(result).hasContentType(MediaType.APPLICATION_JSON);
        assertThat(result.getResponse().getHeader("Location")).isEqualTo("/api/v1/accounts/" + ACCOUNT_ID);
        assertJson(result, FIXTURE.get("accountResponse"));
    }

    private void assertProblem(MvcTestResult result, HttpStatus status, String fixtureName) {
        assertThat(result).hasStatus(status);
        assertThat(result).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
        assertJson(result, FIXTURE.get("problems").get(fixtureName));
    }

    private static String canonicalCreateBody() {
        return FIXTURE.get("createRequest").toString();
    }

    private void assertJson(MvcTestResult result, JsonNode expected) {
        try {
            assertThat(JSON.readTree(result.getResponse().getContentAsString())).isEqualTo(expected);
        } catch (IOException exception) {
            throw new AssertionError("Response was not valid JSON", exception);
        }
    }

    private static JsonNode loadFixture() {
        try (InputStream input = AbstractAccountFrozenContractBehavior.class.getResourceAsStream(
            "/contracts/account/frozen-behavior.json"
        )) {
            if (input == null) {
                throw new IllegalStateException("Frozen Account behavior fixture is missing");
            }
            return JSON.readTree(input);
        } catch (IOException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    private static RequestPostProcessor readToken() {
        return jwt().jwt(token -> token.subject("agent-123").claim("client_id", "test-frontend-client")
            .claim("origin_jti", "refresh-family-123").claim("auth_time", NOW)
            .claim("custom:legal_entity_id", "SG-TEST-ENTITY").claim("scope", "accounts.read"));
    }

    private static RequestPostProcessor writeToken() {
        return jwt().jwt(token -> token.subject("agent-123").claim("client_id", "test-frontend-client")
            .claim("origin_jti", "refresh-family-123").claim("auth_time", NOW)
            .claim("custom:legal_entity_id", "SG-TEST-ENTITY").claim("scope", "accounts.write"));
    }
}
