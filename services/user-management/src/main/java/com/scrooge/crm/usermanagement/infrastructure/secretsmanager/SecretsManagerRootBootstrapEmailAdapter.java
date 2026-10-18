package com.scrooge.crm.usermanagement.infrastructure.secretsmanager;

import com.scrooge.crm.usermanagement.domain.bootstrap.RootBootstrapEmailPort;
import com.scrooge.crm.usermanagement.infrastructure.config.RootBootstrapProperties;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.secretsmanager.SecretsManagerClient;
import software.amazon.awssdk.services.secretsmanager.model.GetSecretValueRequest;

/**
 * Retrieves the root emails only for the private bootstrap task; never logs them. The secret is
 * plain text holding one or more addresses separated by commas, semicolons or whitespace.
 */
@Component
public class SecretsManagerRootBootstrapEmailAdapter implements RootBootstrapEmailPort {

    private final SecretsManagerClient secrets;
    private final String secretId;

    public SecretsManagerRootBootstrapEmailAdapter(SecretsManagerClient secrets, RootBootstrapProperties properties) {
        this.secrets = secrets;
        this.secretId = properties.emailSecretId();
    }

    @Override
    public List<String> rootEmails() {
        if (secretId == null || secretId.isBlank()) {
            throw new IllegalStateException("root bootstrap email secret is not configured");
        }
        String value = secrets.getSecretValue(GetSecretValueRequest.builder().secretId(secretId).build()).secretString();
        List<String> emails = parse(value);
        if (emails.isEmpty()) {
            throw new IllegalStateException("root bootstrap email secret is missing");
        }
        return emails;
    }

    /** Splits, trims and removes case-insensitive duplicates, keeping the first spelling and the order. */
    static List<String> parse(String value) {
        if (value == null) {
            return List.of();
        }
        Map<String, String> unique = new LinkedHashMap<>();
        for (String part : value.split("[,;\\s]+")) {
            String email = part.trim();
            if (!email.isEmpty()) {
                unique.putIfAbsent(email.toLowerCase(Locale.ROOT), email);
            }
        }
        return List.copyOf(unique.values());
    }
}
