package com.scrooge.crm.meetingcopilot.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The AWS-dependent settings are required, not defaulted: a service that
 * starts without them would be unauthenticated or silently useless, so each
 * names exactly what is missing instead.
 */
class ConfigPropertiesTest {

    @Test
    void cognitoNeedsAnIssuerAKeySetAndAtLeastOneAppClient() {
        assertThat(new CognitoProperties("https://issuer", "https://issuer/jwks.json", List.of("app")).allowedClientIds())
                .containsExactly("app");

        assertThatThrownBy(() -> new CognitoProperties("", "https://issuer/jwks.json", List.of("app")))
                .hasMessageContaining("crm.copilot.cognito.issuer-uri");
        assertThatThrownBy(() -> new CognitoProperties("https://issuer", null, List.of("app")))
                .hasMessageContaining("crm.copilot.cognito.jwk-set-uri");
        assertThatThrownBy(() -> new CognitoProperties("https://issuer", "https://issuer/jwks.json", List.of()))
                .hasMessageContaining("crm.copilot.cognito.allowed-client-ids");
        assertThatThrownBy(() -> new CognitoProperties("https://issuer", "https://issuer/jwks.json", List.of(" ")))
                .hasMessageContaining("crm.copilot.cognito.allowed-client-ids");
    }

    @Test
    void plainHttpIssuersAreAcceptedForLoopbackHostsSoTheLocalStandInCanReplaceCognito() {
        for (String base : List.of("http://127.0.0.1:9099", "http://localhost:9099", "http://[::1]:9099", "https://cognito-idp.ap-southeast-1.amazonaws.com/pool")) {
            assertThatCode(() -> new CognitoProperties(base, base + "/.well-known/jwks.json", List.of("app")))
                    .as(base).doesNotThrowAnyException();
        }
    }

    @Test
    void plainHttpIssuersAreRefusedForAnyNonLoopbackHostSoDevAuthCannotRunOffAMachine() {
        for (String base : List.of(
                "http://issuer.example", "http://cognito-idp.ap-southeast-1.amazonaws.com/pool",
                "http://127.0.0.1.evil.example", "http://localhost.evil.example",
                "http://localhost@evil.example", "ftp://localhost", "localhost:9099", "https:///no-host")) {
            assertThatThrownBy(() -> new CognitoProperties(base, "https://issuer/jwks.json", List.of("app")))
                    .as("issuer " + base).isInstanceOf(IllegalStateException.class).hasMessageContaining("issuer-uri");
            assertThatThrownBy(() -> new CognitoProperties("https://issuer", base, List.of("app")))
                    .as("jwks " + base).isInstanceOf(IllegalStateException.class).hasMessageContaining("jwk-set-uri");
        }
    }

    @Test
    void crmNeedsBothServiceBaseUrls() {
        assertThatCode(() -> new CrmProperties("http://client-management", "http://account-management")).doesNotThrowAnyException();

        assertThatThrownBy(() -> new CrmProperties("", "http://account-management"))
                .hasMessageContaining("crm.copilot.crm.client-management-base-url");
        assertThatThrownBy(() -> new CrmProperties("http://client-management", null))
                .hasMessageContaining("crm.copilot.crm.account-management-base-url");
    }

    @Test
    void transactionsAreOffWhenEverythingIsBlankAndOnWhenEverythingIsSet() {
        assertThat(new TransactionProperties("", "", "", "", "").isConfigured()).isFalse();
        assertThat(new TransactionProperties(null, null, null, null, null).isConfigured()).isFalse();
        assertThat(new TransactionProperties("https://bank", "https://idp/token", "id", "secret", "scope").isConfigured()).isTrue();
        assertThat(new TransactionProperties("http://127.0.0.1:8085", "http://127.0.0.1:9099/oauth2/token", "id", "secret", "scope").isConfigured()).isTrue();
    }

    @Test
    void transactionsRefuseToStartHalfConfiguredRatherThanSilentlyRunWithoutThem() {
        assertThatThrownBy(() -> new TransactionProperties("https://bank", "", "id", "secret", "scope"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("partly set");
        assertThatThrownBy(() -> new TransactionProperties("", "", "", "secret", ""))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("partly set");
    }

    @Test
    void transactionUrlsFollowTheSameHttpsUnlessLoopbackRuleAsTheTokenIssuer() {
        assertThatThrownBy(() -> new TransactionProperties("http://bank.example", "https://idp/token", "id", "secret", "scope"))
                .hasMessageContaining("crm.copilot.transactions.base-url");
        assertThatThrownBy(() -> new TransactionProperties("https://bank", "http://idp.example/token", "id", "secret", "scope"))
                .hasMessageContaining("crm.copilot.transactions.token-uri");
    }

    @Test
    void theTransactionClientSecretNeverAppearsWhenTheSettingsArePrinted() {
        String printed = new TransactionProperties("https://bank", "https://idp/token", "id", "very-secret-value", "scope").toString();

        assertThat(printed).doesNotContain("very-secret-value").contains("<redacted>");
    }

    @Test
    void theAnthropicProviderRefusesToStartWithoutAnApiKey() {
        assertThatThrownBy(() -> new AiProperties("anthropic", "", "claude-opus-5-5"))
                .hasMessageContaining("CRM_COPILOT_AI_API_KEY");
        assertThatThrownBy(() -> new AiProperties("anthropic", null, null))
                .hasMessageContaining("CRM_COPILOT_AI_API_KEY");

        // Any other provider (tests leave it unset) is not asked for a key it would never use.
        assertThatCode(() -> new AiProperties(null, null, null)).doesNotThrowAnyException();
    }

    @Test
    void aBlankModelFallsBackToTheDefaultSoAnEmptyEnvLineCannotSendAnEmptyModelName() {
        assertThat(new AiProperties("anthropic", "key", "").model()).isEqualTo(AiProperties.DEFAULT_MODEL);
        assertThat(new AiProperties("anthropic", "key", null).model()).isEqualTo(AiProperties.DEFAULT_MODEL);
        assertThat(new AiProperties("anthropic", "key", "claude-sonnet-5-5").model()).isEqualTo("claude-sonnet-5-5");
    }
}
