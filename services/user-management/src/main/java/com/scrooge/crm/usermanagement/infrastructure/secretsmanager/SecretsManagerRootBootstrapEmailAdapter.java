package com.scrooge.crm.usermanagement.infrastructure.secretsmanager;
import com.scrooge.crm.usermanagement.domain.bootstrap.RootBootstrapEmailPort;
import com.scrooge.crm.usermanagement.infrastructure.config.RootBootstrapProperties;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.secretsmanager.SecretsManagerClient;
import org.springframework.context.annotation.Profile;
import software.amazon.awssdk.services.secretsmanager.model.GetSecretValueRequest;
/** Retrieves the root email only for the private bootstrap task; never logs it. */
@Component
@Profile("!local-test")
public class SecretsManagerRootBootstrapEmailAdapter implements RootBootstrapEmailPort {
 private final SecretsManagerClient secrets; private final String secretId;
 public SecretsManagerRootBootstrapEmailAdapter(SecretsManagerClient secrets, RootBootstrapProperties properties) { this.secrets=secrets; this.secretId=properties.emailSecretId(); }
 @Override public String rootEmail() { if(secretId==null||secretId.isBlank()) throw new IllegalStateException("root bootstrap email secret is not configured"); String value=secrets.getSecretValue(GetSecretValueRequest.builder().secretId(secretId).build()).secretString(); if(value==null||value.isBlank()) throw new IllegalStateException("root bootstrap email secret is missing"); return value; }
}
