package com.scrooge.crm.clientmanagement.infrastructure.lambda;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.secretsmanager.SecretsManagerClient;
import software.amazon.awssdk.services.secretsmanager.model.GetSecretValueRequest;
import software.amazon.awssdk.services.secretsmanager.model.GetSecretValueResponse;
import software.amazon.awssdk.services.secretsmanager.model.ResourceNotFoundException;

/**
 * Proves the Lambda resolves secret <strong>values</strong> at runtime from the secret ARNs supplied
 * as environment configuration. Terraform never places a credential in the Lambda environment, so the
 * importer must fetch the OAuth client credentials and the importer database credentials itself.
 */
class SecretsManagerImporterSecretResolverTest {

    private static final String DB_ARN = "arn:aws:secretsmanager:ap-southeast-1:1:secret:db";
    private static final String OAUTH_ARN = "arn:aws:secretsmanager:ap-southeast-1:1:secret:oauth";

    private final SecretsManagerClient client = mock(SecretsManagerClient.class);

    @Test
    void mapsDatabaseAndOAuthSecretsOntoSpringProperties() {
        when(client.getSecretValue(any(GetSecretValueRequest.class)))
            .thenAnswer(invocation -> {
                String secretId = invocation.getArgument(0, GetSecretValueRequest.class).secretId();
                if (DB_ARN.equals(secretId)) {
                    return GetSecretValueResponse.builder()
                        .secretString("{\"username\":\"importer_ro\",\"password\":\"db-pass\"}")
                        .build();
                }
                return GetSecretValueResponse.builder()
                    .secretString("{\"client_id\":\"cm-import\",\"client_secret\":\"oauth-pass\"}")
                    .build();
            });

        Map<String, String> properties = new SecretsManagerImporterSecretResolver(
            client, Map.of("CRM_IMPORT_DB_SECRET_ARN", DB_ARN, "CRM_CORE_BANKING_OAUTH_SECRET_ARN", OAUTH_ARN))
            .resolve();

        assertThat(properties)
            .containsEntry("spring.datasource.username", "importer_ro")
            .containsEntry("spring.datasource.password", "db-pass")
            .containsEntry("spring.security.oauth2.client.registration.core-banking-changes.client-id", "cm-import")
            .containsEntry("spring.security.oauth2.client.registration.core-banking-changes.client-secret",
                "oauth-pass");
        // Only the two declared ARNs are ever read, and nothing else.
        verify(client, times(2)).getSecretValue(any(GetSecretValueRequest.class));
    }

    @Test
    void rejectsAMissingSecretArnInsteadOfBootingWithoutCredentials() {
        assertThatThrownBy(() -> new SecretsManagerImporterSecretResolver(client, Map.of())
            .resolve())
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("CRM_IMPORT_DB_SECRET_ARN")
            .hasMessageNotContaining("password");
    }

    @Test
    void surfacesAnUnreadableSecretWithoutLeakingItsValue() {
        when(client.getSecretValue(any(GetSecretValueRequest.class)))
            .thenThrow(ResourceNotFoundException.builder().message("nope").build());

        assertThatThrownBy(() -> new SecretsManagerImporterSecretResolver(
            client, Map.of("CRM_IMPORT_DB_SECRET_ARN", DB_ARN, "CRM_CORE_BANKING_OAUTH_SECRET_ARN", OAUTH_ARN))
            .resolve())
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("CRM_IMPORT_DB_SECRET_ARN")
            .hasMessageNotContaining("db-pass");
    }

    @Test
    void rejectsAMalformedSecretDocument() {
        when(client.getSecretValue(any(GetSecretValueRequest.class)))
            .thenReturn(GetSecretValueResponse.builder().secretString("not-json").build());

        assertThatThrownBy(() -> new SecretsManagerImporterSecretResolver(
            client, Map.of("CRM_IMPORT_DB_SECRET_ARN", DB_ARN, "CRM_CORE_BANKING_OAUTH_SECRET_ARN", OAUTH_ARN))
            .resolve())
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("CRM_IMPORT_DB_SECRET_ARN");
    }
}
