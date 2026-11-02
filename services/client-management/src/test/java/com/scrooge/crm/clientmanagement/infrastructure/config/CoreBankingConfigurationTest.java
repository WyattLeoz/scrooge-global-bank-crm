package com.scrooge.crm.clientmanagement.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.oauth2.client.registration.ClientRegistration;

/**
 * Proves the core-banking change-stream configuration is trusted-configuration only: the machine
 * client secret and client id have no plaintext default and must be supplied by environment
 * variables (AWS Secrets Manager at runtime), the read scope is the transaction-read scope, and no
 * value can arrive through request data.
 */
class CoreBankingConfigurationTest {

    private final YamlPropertySourceLoader loader = new YamlPropertySourceLoader();

    @Test
    void clientCredentialsHaveNoPlaintextDefault() throws IOException {
        for (String profile : new String[] {"application-local.yml", "application-prod.yml"}) {
            assertThat(property(profile, "spring.security.oauth2.client.registration.core-banking-changes.client-id"))
                .isEqualTo("${CRM_CORE_BANKING_CLIENT_ID}");
            assertThat(property(profile, "spring.security.oauth2.client.registration.core-banking-changes.client-secret"))
                .isEqualTo("${CRM_CORE_BANKING_CLIENT_SECRET}");
            assertThat(property(profile, "spring.security.oauth2.client.registration.core-banking-changes.scope"))
                .hasToString("core-banking/transactions.read");
            assertThat(property(profile, "spring.security.oauth2.client.registration.core-banking-changes.authorization-grant-type"))
                .hasToString("client_credentials");
        }
    }

    @Test
    void changeStreamBaseUrlAndIdentifiersComeFromTrustedConfiguration() throws IOException {
        assertThat(property("application.yml", "crm.core-banking.base-url"))
            .isEqualTo("${CRM_CORE_BANKING_BASE_URL}");
        assertThat(property("application.yml", "crm.core-banking.legal-entity-id"))
            .isEqualTo("${CRM_LEGAL_ENTITY_ID}");
        assertThat(property("application.yml", "crm.core-banking.source-system"))
            .isEqualTo("${CRM_CORE_BANKING_SOURCE_SYSTEM:CORE-BANK}");
    }

    @Test
    void exampleEnvironmentDocumentsCoreBankingWithoutAPlaintextSecret() throws IOException {
        String example = Files.readString(Path.of(".env.example"));

        assertThat(example)
            .contains("CRM_CORE_BANKING_BASE_URL=")
            .contains("CRM_CORE_BANKING_CLIENT_ID=")
            .contains("CRM_CORE_BANKING_CLIENT_SECRET=")
            .contains("CRM_CORE_BANKING_TOKEN_URI=");
        // The documented placeholder must never look like a real, usable credential.
        assertThat(example).contains("CRM_CORE_BANKING_CLIENT_SECRET=replace-with-a-synthetic-local-secret");
    }

    @Test
    void theRegistrationIsAClientCredentialsMachineIdentityWithTheReadScope() throws IOException {
        ClientRegistration registration = ClientRegistration.withRegistrationId("core-banking-changes")
            .clientId(required("spring.security.oauth2.client.registration.core-banking-changes.client-id"))
            .clientSecret(required("spring.security.oauth2.client.registration.core-banking-changes.client-secret"))
            .authorizationGrantType(org.springframework.security.oauth2.core.AuthorizationGrantType.CLIENT_CREDENTIALS)
            .clientAuthenticationMethod(org.springframework.security.oauth2.core.ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
            .tokenUri(required("spring.security.oauth2.client.provider.core-banking.token-uri"))
            .scope("core-banking/transactions.read")
            .build();

        assertThat(registration.getScopes()).containsExactly("core-banking/transactions.read");
    }

    @Test
    void propertiesRejectUntrustedValues() {
        assertThatIllegalArgumentException().isThrownBy(() ->
            properties("http://simulator.example.internal", Duration.ofSeconds(2), "SG", "CORE-BANK", 100, 500));
        assertThatIllegalArgumentException().isThrownBy(() ->
            properties("https://simulator.example.internal/changes", Duration.ofSeconds(2), "SG", "CORE-BANK", 100, 500));
        assertThatIllegalArgumentException().isThrownBy(() ->
            properties("https://simulator.example.internal", Duration.ZERO, "SG", "CORE-BANK", 100, 500));
        assertThatIllegalArgumentException().isThrownBy(() ->
            properties("https://simulator.example.internal", Duration.ofSeconds(2), " ", "CORE-BANK", 100, 500));
        assertThatIllegalArgumentException().isThrownBy(() ->
            properties("https://simulator.example.internal", Duration.ofSeconds(2), "SG", "CORE-BANK", 600, 500));
    }

    @Test
    void propertiesAcceptHttpsAndLoopback() {
        assertThatCode(() ->
            properties("https://simulator.example.internal", Duration.ofSeconds(2), "SG", "CORE-BANK", 100, 500))
            .doesNotThrowAnyException();
        assertThatCode(() ->
            properties("http://127.0.0.1:9099", Duration.ofSeconds(2), "SG", "CORE-BANK", 100, 500))
            .doesNotThrowAnyException();
    }

    @Test
    void privateHttpIsAcceptedOnlyForTheExactlyAllowedUrl() {
        URI allowed = URI.create("http://core-banking-simulator.crm.local:8080");
        assertThatCode(() -> new CoreBankingProperties(allowed, Duration.ofSeconds(2), "SG", "CORE-BANK", 100, 500,
            null, allowed)).doesNotThrowAnyException();
        assertThatIllegalArgumentException().isThrownBy(() -> new CoreBankingProperties(
            URI.create("http://other.crm.local:8080"), Duration.ofSeconds(2), "SG", "CORE-BANK", 100, 500, null, allowed));
        assertThatIllegalArgumentException().isThrownBy(() -> new CoreBankingProperties(
            URI.create("http://core-banking-simulator.crm.local:8080/changes"), Duration.ofSeconds(2), "SG", "CORE-BANK",
            100, 500, null, allowed));
    }

    @Test
    void awsProfileAllowsOnlyTheSimulatorAndRegistersTheMachineClient() throws IOException {
        // Files are the default source, so the web service starts without the simulator's URL; the
        // defaults only make the unused OAuth registration resolvable.
        assertThat(property("application-aws.yml", "crm.core-banking.allowed-private-http-base-url"))
            .isEqualTo("${CRM_CORE_BANKING_BASE_URL:}");
        assertThat(property("application-aws.yml", "spring.security.oauth2.client.registration.core-banking-changes.client-id"))
            .isEqualTo("${CRM_CORE_BANKING_CLIENT_ID:unconfigured}");
        assertThat(property("application-aws.yml", "spring.security.oauth2.client.registration.core-banking-changes.client-secret"))
            .isEqualTo("${CRM_CORE_BANKING_CLIENT_SECRET:unconfigured}");
        assertThat(property("application-aws.yml", "spring.security.oauth2.client.provider.core-banking.token-uri"))
            .isEqualTo("${CRM_CORE_BANKING_BASE_URL:http://127.0.0.1:1}/oauth/token");
    }

    private static CoreBankingProperties properties(
        String baseUrl, Duration timeout, String legalEntityId, String sourceSystem, int pageSize, int maxPageSize
    ) {
        return new CoreBankingProperties(URI.create(baseUrl), timeout, legalEntityId, sourceSystem, pageSize,
            maxPageSize, null);
    }

    private static String required(String name) throws IOException {
        Object value = new CoreBankingConfigurationTest().property("application-local.yml", name);
        return value == null ? null : value.toString();
    }

    private Object property(String name) throws IOException {
        return property("application.yml", name);
    }

    private Object property(String resource, String name) throws IOException {
        return loader.load(resource, new ClassPathResource(resource)).getFirst().getProperty(name);
    }
}
