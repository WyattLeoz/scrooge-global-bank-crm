package com.scrooge.crm.clientmanagement.infrastructure.lambda;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;
import software.amazon.awssdk.services.secretsmanager.SecretsManagerClient;
import software.amazon.awssdk.services.secretsmanager.model.GetSecretValueRequest;

/**
 * Resolves the importer's runtime credentials from AWS Secrets Manager.
 *
 * <p>
 * Lambda has no ECS-style {@code valueFrom} secret injection, so Terraform supplies only the secret
 * <strong>ARNs</strong> and the importer fetches the values at runtime. Terraform therefore never
 * stores a credential in the Lambda environment or in Terraform state.
 *
 * <p>
 * Two secrets are read: the importer's least-privilege database credential and the core-banking
 * change-stream OAuth client credential. The resolved values are returned as Spring property
 * defaults, so an explicit environment override still wins. No secret value is ever logged or
 * included in an error message.
 */
public final class SecretsManagerImporterSecretResolver {

    public static final String DB_SECRET_ARN_KEY = "CRM_IMPORT_DB_SECRET_ARN";
    public static final String OAUTH_SECRET_ARN_KEY = "CRM_CORE_BANKING_OAUTH_SECRET_ARN";

    private final SecretsManagerClient client;
    private final Map<String, String> environment;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public SecretsManagerImporterSecretResolver(SecretsManagerClient client, Map<String, String> environment) {
        this.client = client;
        this.environment = Map.copyOf(environment);
    }

    /**
     * Reads the two declared secrets and maps them onto canonical Spring property names, so the
     * resolved values can be supplied as low-precedence defaults that an explicit environment
     * override still wins.
     */
    public Map<String, String> resolve() {
        Map<String, String> resolved = new LinkedHashMap<>();
        JsonNode database = readSecret(DB_SECRET_ARN_KEY);
        resolved.put("spring.datasource.username", requiredText(database, "username", DB_SECRET_ARN_KEY));
        resolved.put("spring.datasource.password", requiredText(database, "password", DB_SECRET_ARN_KEY));

        JsonNode oauth = readSecret(OAUTH_SECRET_ARN_KEY);
        resolved.put("spring.security.oauth2.client.registration.core-banking-changes.client-id",
            requiredText(oauth, "client_id", OAUTH_SECRET_ARN_KEY));
        resolved.put("spring.security.oauth2.client.registration.core-banking-changes.client-secret",
            requiredText(oauth, "client_secret", OAUTH_SECRET_ARN_KEY));
        return resolved;
    }

    private JsonNode readSecret(String environmentKey) {
        String secretArn = environment.get(environmentKey);
        if (secretArn == null || secretArn.isBlank()) {
            throw new IllegalStateException(environmentKey + " is required to resolve importer credentials");
        }
        String secretString;
        try {
            secretString = client.getSecretValue(GetSecretValueRequest.builder().secretId(secretArn).build())
                .secretString();
        } catch (RuntimeException unreadable) {
            // The ARN is named, but the secret value and the SDK message are never echoed.
            throw new IllegalStateException("Unable to read the secret named by " + environmentKey, unreadable);
        }
        if (secretString == null || secretString.isBlank()) {
            throw new IllegalStateException("The secret named by " + environmentKey + " has no string value");
        }
        try {
            JsonNode document = objectMapper.readTree(secretString);
            if (document == null || !document.isObject()) {
                throw new IllegalStateException("The secret named by " + environmentKey + " is not a JSON object");
            }
            return document;
        } catch (IllegalStateException malformed) {
            throw malformed;
        } catch (Exception malformed) {
            throw new IllegalStateException("The secret named by " + environmentKey + " is not valid JSON", malformed);
        }
    }

    private static String requiredText(JsonNode document, String field, String environmentKey) {
        JsonNode value = document.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw new IllegalStateException(
                "The secret named by " + environmentKey + " is missing the '" + field + "' field");
        }
        return value.asText();
    }
}
