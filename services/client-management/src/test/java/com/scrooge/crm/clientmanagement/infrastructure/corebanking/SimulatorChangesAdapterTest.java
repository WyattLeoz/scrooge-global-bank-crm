package com.scrooge.crm.clientmanagement.infrastructure.corebanking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.clientmanagement.domain.importing.CoreBankingException;
import com.scrooge.crm.clientmanagement.domain.importing.CoreBankingFailureCategory;
import com.scrooge.crm.clientmanagement.domain.importing.SourceChangePage;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionRejectionReason;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionStatus;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionType;
import com.scrooge.crm.clientmanagement.infrastructure.config.CoreBankingProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.client.web.client.RequestAttributeClientRegistrationIdResolver;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * Contract tests for the core-banking change-stream adapter. Proves the exact request path and
 * query parameters, the machine client registration id (OAuth scope), the response content-type and
 * envelope validation, and the safe error classification consumed by the import worker.
 */
class SimulatorChangesAdapterTest {

    private static final String ENTITY = "SG-TEST-ENTITY";
    private static final String SOURCE = "CORE-BANK";
    private static final String REGISTRATION_ID = "core-banking-changes";
    private static final String CHANGES_PATH = "/transactions/changes";

    @ParameterizedTest
    @CsvSource({
        "oauth-failure.json,OAUTH_FAILURE",
        "timeout.json,TIMEOUT",
        "unavailable.json,UNAVAILABLE"
    })
    void failureFixturesDriveAdapterClassification(String fixtureName, String category) throws Exception {
        JsonNode scenario = new ObjectMapper().readTree(read(fixtureName));
        var fixture = fixture(50);
        fixture.server.expect(requestTo("https://simulator.test" + CHANGES_PATH + "?limit=50"))
            .andRespond(request -> {
                if (scenario.has("httpStatus")) {
                    return withStatus(HttpStatus.valueOf(scenario.get("httpStatus").asInt())).createResponse(request);
                }
                throw new java.net.SocketTimeoutException(scenario.get("transportFailure").asText());
            });

        assertThatThrownBy(() -> fixture.adapter.fetchPage(null))
            .isInstanceOfSatisfying(CoreBankingException.class,
                failure -> assertThat(failure.category().name()).isEqualTo(category));
        fixture.server.verify();
    }

    @Test
    void firstRequestOmitsCursorAndRequestsBoundedPage() {
        var fixture = fixture(25);
        fixture.server.expect(requestTo("https://simulator.test" + CHANGES_PATH + "?limit=25"))
            .andExpect(method(HttpMethod.GET))
            .andRespond(withSuccess(firstPage(), MediaType.APPLICATION_JSON));

        SourceChangePage page = fixture.adapter.fetchPage(null);

        fixture.server.verify();
        assertThat(page.transactions()).hasSize(2);
        assertThat(page.nextCursor()).isEqualTo("cursor-page-2");
        assertThat(page.hasMore()).isTrue();
        assertThat(page.rejections()).isEmpty();
        assertThat(fixture.registrationIds).containsExactly(REGISTRATION_ID);
    }

    @Test
    void continuationSendsOpaqueCursorVerbatim() {
        var fixture = fixture(25);
        fixture.server.expect(requestTo("https://simulator.test" + CHANGES_PATH + "?limit=25&cursor=cursor-page-2"))
            .andExpect(method(HttpMethod.GET))
            .andRespond(withSuccess(continuationPage(), MediaType.APPLICATION_JSON));

        SourceChangePage page = fixture.adapter.fetchPage("cursor-page-2");

        fixture.server.verify();
        assertThat(page.transactions()).singleElement().satisfies(transaction -> {
            assertThat(transaction.sourceSystem()).isEqualTo(SOURCE);
            assertThat(transaction.bankTransactionId()).isEqualTo("BTX-3");
            assertThat(transaction.clientId()).isEqualTo(UUID.fromString("11111111-1111-4111-8111-111111111111"));
            assertThat(transaction.accountId()).isEqualTo(UUID.fromString("22222222-2222-4222-8222-222222222222"));
            assertThat(transaction.legalEntityId()).isEqualTo(ENTITY);
            assertThat(transaction.type()).isEqualTo(TransactionType.DEPOSIT);
            assertThat(transaction.amount()).isEqualByComparingTo("10.0000");
            assertThat(transaction.currency()).isEqualTo("SGD");
            assertThat(transaction.status()).isEqualTo(TransactionStatus.COMPLETED);
        });
        assertThat(page.nextCursor()).isNull();
        assertThat(page.hasMore()).isFalse();
    }

    @Test
    void emptyPageIsAValidCompletion() {
        var fixture = fixture(50);
        fixture.server.expect(requestTo("https://simulator.test" + CHANGES_PATH + "?limit=50"))
            .andRespond(withSuccess(emptyPage(), MediaType.APPLICATION_JSON));

        SourceChangePage page = fixture.adapter.fetchPage(null);

        assertThat(page.transactions()).isEmpty();
        assertThat(page.rejections()).isEmpty();
        assertThat(page.nextCursor()).isNull();
        assertThat(page.hasMore()).isFalse();
    }

    @Test
    void invalidRecordsAreCollectedWithoutBlockingTheValidRecord() {
        var fixture = fixture(50);
        fixture.server.expect(requestTo("https://simulator.test" + CHANGES_PATH + "?limit=50"))
            .andRespond(withSuccess(read("invalid-record.json"), MediaType.APPLICATION_JSON));

        SourceChangePage page = fixture.adapter.fetchPage(null);

        assertThat(page.transactions()).singleElement()
            .extracting(transaction -> transaction.bankTransactionId())
            .isEqualTo("BTX-OK");
        assertThat(page.rejections()).extracting(rejection -> rejection.reason()).containsExactlyInAnyOrder(
            TransactionRejectionReason.INVALID_ENUM_VALUE,
            TransactionRejectionReason.INVALID_MONEY,
            TransactionRejectionReason.LEGAL_ENTITY_MISMATCH);
        assertThat(page.rejections()).allSatisfy(rejection -> {
            assertThat(rejection.sourceRecordKey()).isNotBlank();
            // Rejection evidence never carries the raw payload or an amount.
            assertThat(rejection.sanitizedDetail()).doesNotContain("amount");
        });
        assertThat(page.nextCursor()).isEqualTo("cursor-page-invalid");
    }

    @Test
    void malformedEnvelopeFailsWithoutAdvancingProgress() {
        var fixture = fixture(50);
        fixture.server.expect(requestTo("https://simulator.test" + CHANGES_PATH + "?limit=50"))
            .andRespond(withSuccess(read("malformed-envelope.json"), MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> fixture.adapter.fetchPage(null))
            .isInstanceOfSatisfying(CoreBankingException.class,
                failure -> assertThat(failure.category()).isEqualTo(CoreBankingFailureCategory.MALFORMED_ENVELOPE));
    }

    @Test
    void unsupportedMediaTypeIsRejected() {
        var fixture = fixture(50);
        fixture.server.expect(requestTo("https://simulator.test" + CHANGES_PATH + "?limit=50"))
            .andRespond(withSuccess("not-json", MediaType.TEXT_PLAIN));

        assertThatThrownBy(() -> fixture.adapter.fetchPage(null))
            .isInstanceOfSatisfying(CoreBankingException.class,
                failure -> assertThat(failure.category()).isEqualTo(CoreBankingFailureCategory.UNSUPPORTED_MEDIA_TYPE));
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    void authenticationRejectionIsClassifiedAsOAuthFailure(int status) {
        var fixture = fixture(50);
        fixture.server.expect(requestTo("https://simulator.test" + CHANGES_PATH + "?limit=50"))
            .andRespond(withStatus(HttpStatus.valueOf(status)));

        assertThatThrownBy(() -> fixture.adapter.fetchPage(null))
            .isInstanceOfSatisfying(CoreBankingException.class,
                failure -> assertThat(failure.category()).isEqualTo(CoreBankingFailureCategory.OAUTH_FAILURE));
    }

    @Test
    void connectionTimeoutIsClassifiedAsTimeout() {
        var fixture = fixture(50);
        fixture.server.expect(requestTo("https://simulator.test" + CHANGES_PATH + "?limit=50"))
            .andRespond(request -> {
                throw new java.net.SocketTimeoutException("read timed out");
            });

        assertThatThrownBy(() -> fixture.adapter.fetchPage(null))
            .isInstanceOfSatisfying(CoreBankingException.class,
                failure -> assertThat(failure.category()).isEqualTo(CoreBankingFailureCategory.TIMEOUT));
    }

    @ParameterizedTest
    @ValueSource(ints = {429, 500, 502, 503})
    void transientSourceFailuresAreClassifiedAsUnavailable(int status) {
        var fixture = fixture(50);
        fixture.server.expect(requestTo("https://simulator.test" + CHANGES_PATH + "?limit=50"))
            .andRespond(withStatus(HttpStatus.valueOf(status)));

        assertThatThrownBy(() -> fixture.adapter.fetchPage(null))
            .isInstanceOfSatisfying(CoreBankingException.class,
                failure -> assertThat(failure.category()).isEqualTo(CoreBankingFailureCategory.UNAVAILABLE));
    }

    @Test
    void connectionRefusedIsClassifiedAsUnavailable() {
        var fixture = fixture(50);
        fixture.server.expect(requestTo("https://simulator.test" + CHANGES_PATH + "?limit=50"))
            .andRespond(request -> {
                throw new IOException("connection refused");
            });

        assertThatThrownBy(() -> fixture.adapter.fetchPage(null))
            .isInstanceOfSatisfying(CoreBankingException.class,
                failure -> assertThat(failure.category()).isEqualTo(CoreBankingFailureCategory.UNAVAILABLE));
    }

    @Test
    void responseLargerThanTheBoundedPageSizeIsRejected() {
        var fixture = fixture(1);
        fixture.server.expect(requestTo("https://simulator.test" + CHANGES_PATH + "?limit=1"))
            .andRespond(withSuccess(firstPage(), MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> fixture.adapter.fetchPage(null))
            .isInstanceOfSatisfying(CoreBankingException.class,
                failure -> assertThat(failure.category()).isEqualTo(CoreBankingFailureCategory.MALFORMED_ENVELOPE));
    }

    @ParameterizedTest
    @CsvSource({
        "01-successful.json,12,0",
        "02-partially-successful.json,2,6",
        "03-all-records-rejected.json,0,6",
        "07-empty.json,0,0"
    })
    void projectBriefScenarioFilesAreParsedWithTheirExpectedCounts(String file, int accepted, int rejected) throws IOException {
        var fixture = fixture(100);
        fixture.server.expect(requestTo("https://simulator.test" + CHANGES_PATH + "?limit=100"))
            .andRespond(withSuccess(Files.readString(Path.of("src/test/resources/contracts/simulator/scenarios", file)), MediaType.APPLICATION_JSON));

        SourceChangePage page = fixture.adapter.fetchPage(null);

        assertThat(page.transactions()).hasSize(accepted);
        assertThat(page.rejections()).hasSize(rejected);
        assertThat(page.rejections()).allSatisfy(rejection -> {
            assertThat(rejection.reason()).isNotNull();
            assertThat(rejection.sanitizedDetail()).isNotBlank();
        });
        if (file.equals("01-successful.json")) {
            for (TransactionType type : TransactionType.values()) {
                for (TransactionStatus status : TransactionStatus.values()) {
                    assertThat(page.transactions().stream().filter(transaction -> transaction.type() == type && transaction.status() == status))
                        .hasSize(2);
                }
            }
        }
        fixture.server.verify();
    }

    @ParameterizedTest
    @CsvSource({
        "04-malformed-envelope.json,application/json,MALFORMED_ENVELOPE",
        "05-corrupted-json.txt,application/json,MALFORMED_ENVELOPE",
        "06-unsupported-format.xml,application/xml,UNSUPPORTED_MEDIA_TYPE"
    })
    void projectBriefRawFailureFilesAreRejectedWithoutNormalization(String file, String mediaType, String category) throws IOException {
        var fixture = fixture(100);
        fixture.server.expect(requestTo("https://simulator.test" + CHANGES_PATH + "?limit=100"))
            .andRespond(withSuccess(Files.readString(Path.of("src/test/resources/contracts/simulator/scenarios", file)), MediaType.parseMediaType(mediaType)));

        assertThatThrownBy(() -> fixture.adapter.fetchPage(null))
            .isInstanceOfSatisfying(CoreBankingException.class,
                failure -> assertThat(failure.category().name()).isEqualTo(category));
        fixture.server.verify();
    }

    private Fixture fixture(int pageSize) {
        List<String> registrationIds = new CopyOnWriteArrayList<>();
        var resolver = new RequestAttributeClientRegistrationIdResolver();
        RestClient.Builder builder = RestClient.builder().baseUrl("https://simulator.test")
            .requestInterceptor((request, body, execution) -> {
                String registrationId = resolver.resolve(request);
                if (registrationId != null) {
                    registrationIds.add(registrationId);
                }
                return execution.execute(request, body);
            });
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        CoreBankingProperties properties = new CoreBankingProperties(
            URI.create("https://simulator.test"), Duration.ofSeconds(5), ENTITY, SOURCE, pageSize, 100, null);
        return new Fixture(new SimulatorChangesAdapter(builder.build(), properties), server, registrationIds);
    }

    private static String firstPage() {
        return read("first-page.json");
    }

    private static String continuationPage() {
        return read("continuation.json");
    }

    private static String emptyPage() {
        return read("empty-completion.json");
    }

    private static String read(String fixture) {
        try {
            return Files.readString(Path.of("src/test/resources/contracts/simulator/" + fixture));
        } catch (IOException failure) {
            throw new IllegalStateException("missing simulator fixture " + fixture, failure);
        }
    }

    private record Fixture(SimulatorChangesAdapter adapter, MockRestServiceServer server, List<String> registrationIds) {
    }
}
