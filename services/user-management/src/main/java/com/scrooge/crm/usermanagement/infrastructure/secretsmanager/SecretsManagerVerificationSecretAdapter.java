package com.scrooge.crm.usermanagement.infrastructure.secretsmanager;

import com.scrooge.crm.usermanagement.domain.VerificationSecretPort;
import com.scrooge.crm.usermanagement.infrastructure.config.VerificationProperties;
import java.nio.charset.StandardCharsets;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.secretsmanager.SecretsManagerClient;
import org.springframework.context.annotation.Profile;
import software.amazon.awssdk.services.secretsmanager.model.GetSecretValueRequest;

/** Reads the verification secret once per process; never logs or returns it as text. */
@Component
@Profile("!local-test")
public class SecretsManagerVerificationSecretAdapter implements VerificationSecretPort {
    private final SecretsManagerClient secrets;
    private final String secretId;
    private volatile byte[] cached;

    public SecretsManagerVerificationSecretAdapter(SecretsManagerClient secrets, VerificationProperties properties) {
        this.secrets = secrets;
        this.secretId = properties.secretId();
    }

    @Override
    public byte[] verificationSecret() {
        byte[] value = cached;
        if (value == null) {
            synchronized (this) {
                value = cached;
                if (value == null) {
                    String secret = secrets.getSecretValue(GetSecretValueRequest.builder().secretId(secretId).build()).secretString();
                    if (secret == null || secret.isBlank()) {
                        throw new IllegalStateException("verification secret is missing");
                    }
                    cached = value = secret.getBytes(StandardCharsets.UTF_8);
                }
            }
        }
        return value.clone();
    }
}
