package com.scrooge.crm.usermanagement.infrastructure.secretsmanager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.infrastructure.config.VerificationProperties;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.secretsmanager.SecretsManagerClient;
import software.amazon.awssdk.services.secretsmanager.model.GetSecretValueRequest;
import software.amazon.awssdk.services.secretsmanager.model.GetSecretValueResponse;

class SecretsManagerVerificationSecretAdapterTest {

    @Test
    void readsTheSecretOnceAndDoesNotExposeItsCachedArray() {
        SecretsManagerClient client = mock(SecretsManagerClient.class);
        when(client.getSecretValue(org.mockito.ArgumentMatchers.any(GetSecretValueRequest.class)))
                .thenReturn(GetSecretValueResponse.builder().secretString("test-value").build());
        SecretsManagerVerificationSecretAdapter adapter = new SecretsManagerVerificationSecretAdapter(
                client, new VerificationProperties("secret-id", "us-east-1"));

        byte[] first = adapter.verificationSecret();
        first[0] = 'x';

        assertThat(adapter.verificationSecret()).isEqualTo("test-value".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        verify(client, times(1)).getSecretValue(org.mockito.ArgumentMatchers.any(GetSecretValueRequest.class));
    }
}
