package com.scrooge.crm.clientmanagement.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Frozen compatibility baseline for the published {@code openapi/client-management-v1.json}, the
 * artifact generated from the running application (see README.md): the routes consumers depend on
 * are present and the whole artifact is byte-stable against the recorded SHA-256.
 *
 * <p>These tests are Docker-free and run under Surefire.
 */
class CompatibilityContractTest {

    private static final Path FIXTURE_DIR = Path.of("src", "test", "resources", "contracts", "compatibility");
    private static final Path GENERATED_CONTRACT = Path.of("openapi", "client-management-v1.json");

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void generatedArtifactAdvertisesAccountAndTransactionReadRoutes() throws Exception {
        // The generated artifact (produced from the running application) advertises the Account
        // routes and the three read-only transaction routes. No transaction write operation may appear.
        JsonNode generated = objectMapper.readTree(Files.readString(GENERATED_CONTRACT));
        assertThat(generated.path("paths").has("/api/v1/accounts"))
            .as("generated artifact must advertise the implemented Account routes")
            .isTrue();
        assertThat(generated.path("paths").has("/api/v1/accounts/{accountId}")).isTrue();
        assertThat(generated.path("paths").has("/api/v1/clients/{clientId}/accounts")).isTrue();
        assertThat(generated.path("components").path("schemas").has("CreateAccountRequest")).isTrue();
        assertThat(generated.path("components").path("schemas").has("AccountResponse")).isTrue();
        assertThat(generated.path("components").path("schemas").has("AccountPageResponse")).isTrue();
        assertThat(generated.path("paths").has("/api/v1/clients/{clientId}/transactions")).isTrue();
        assertThat(generated.path("paths").has("/api/v1/accounts/{accountId}/transactions")).isTrue();
        assertThat(generated.path("paths").has("/api/v1/transactions/{transactionId}"))
            .as("generated artifact advertises the implemented Transaction read route")
            .isTrue();
        assertThat(generated.path("components").path("schemas").has("TransactionResponse")).isTrue();
        assertThat(generated.path("components").path("schemas").has("TransactionPageResponse")).isTrue();
        assertThat(generated.path("components").path("schemas").has("TransactionPageMetadata")).isTrue();
        assertThat(generated.path("paths").has("/api/v1/clients")).isTrue();
        // /verify is the brief's name for sending the upload link. It is never the retired standalone approval.
        var verifyPath = generated.path("paths").path("/api/v1/clients/{clientId}/verify");
        assertThat(verifyPath.path("post").path("operationId").asText()).isEqualTo("verifyClient");
        assertThat(verifyPath.path("post").path("requestBody").isMissingNode()).isTrue();
        assertThat(verifyPath.path("post").path("security").get(0).path("bearerAuth").get(0).asText())
            .isEqualTo("client-management/clients.write");
        assertThat(generated.path("paths").has("/api/v1/clients/{clientId}/verification-evidence")).isFalse();
        var reviewPath = generated.path("paths").path("/api/v1/clients/{clientId}/verification-reviews");
        assertThat(reviewPath.path("post").path("operationId").asText()).isEqualTo("submitVerificationReview");
        assertThat(reviewPath.path("get").path("operationId").asText()).isEqualTo("listVerificationReviews");
        assertThat(reviewPath.path("post").path("security").get(0).path("bearerAuth").get(0).asText())
            .isEqualTo("client-management/clients.write");
        assertThat(reviewPath.path("get").path("security").get(0).path("bearerAuth").get(0).asText())
            .isEqualTo("client-management/clients.read");
        assertThat(generated.path("components").path("schemas").path("SubmitVerificationReviewRequest")
            .path("properties").has("reviewedBy")).isFalse();

        // Hash canonical repository bytes; Windows checkouts may convert LF to CRLF.
        String frozenHash = readFixtureText("client-management-v1.sha256");
        String actualHash = java.util.HexFormat.of().formatHex(
            MessageDigest.getInstance("SHA-256").digest(Files.readString(GENERATED_CONTRACT)
                .replace("\r\n", "\n").getBytes(StandardCharsets.UTF_8)));
        assertThat(actualHash)
            .as("the full generated Client API baseline, including paths, security, schemas and examples")
            .isEqualTo(frozenHash);
    }

    private String readFixtureText(String name) throws Exception {
        return Files.readString(FIXTURE_DIR.resolve(name)).trim();
    }
}
