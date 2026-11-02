package com.scrooge.crm.clientmanagement.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class OnboardingPropertiesTest {

    private static final String CLOUDFRONT = "https://d1234abcd.cloudfront.net/onboard/verify";

    private final ApplicationContextRunner context = new ApplicationContextRunner()
        .withUserConfiguration(Properties.class);

    @Test
    void theAwsProviderTakesAPublicHttpsUrl() {
        assertThat(aws(CLOUDFRONT).portalUrl()).isEqualTo(CLOUDFRONT);
        assertThat(aws(" " + CLOUDFRONT + " ").portalUrl()).isEqualTo(CLOUDFRONT);
        assertThat(new OnboardingProperties("AWS", null, null, null, null, null, CLOUDFRONT).provider()).isEqualTo("aws");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "http://d1234abcd.cloudfront.net/onboard/verify", "ftp://example.com/x",
        "https://localhost:5173/onboard/verify", "https://LOCALHOST/onboard/verify", "https://app.localhost/x",
        "https://localhost./x", "https://127.0.0.1/x", "https://127.10.0.3/x", "https://[::1]/x",
        "https://[0:0:0:0:0:0:0:1]/x", "https://0.0.0.0/x", "https:///onboard/verify", "not a url"})
    void theAwsProviderRefusesABlankHttpOrLocalUrl(String portalUrl) {
        assertThatIllegalArgumentException().isThrownBy(() -> aws(portalUrl))
            .withMessageContaining("crm.onboarding.portal-url");
    }

    @Test
    void anyProviderButLocalGetsTheAwsChecks() {
        assertThatIllegalArgumentException().isThrownBy(() ->
            new OnboardingProperties(null, null, null, null, null, null, null));
        assertThatIllegalArgumentException().isThrownBy(() ->
            new OnboardingProperties("other", null, null, null, null, null, "http://localhost:5173/x"));
    }

    @Test
    void theLocalProviderDefaultsToTheLocalFrontend() {
        assertThat(new OnboardingProperties("local", null, null, null, null, null, null).portalUrl())
            .isEqualTo("http://localhost:5173/onboard/verify");
        assertThat(new OnboardingProperties("local", null, null, null, null, null, "http://localhost:4173/v").portalUrl())
            .isEqualTo("http://localhost:4173/v");
    }

    @Test
    void ordinaryHostsAreNotLocal() {
        assertThat(OnboardingProperties.isLocalHost("d1234abcd.cloudfront.net")).isFalse();
        assertThat(OnboardingProperties.isLocalHost("localhost.example.com")).isFalse();
        assertThat(OnboardingProperties.isLocalHost("10.0.0.5")).isFalse();
    }

    @Test
    void startupFailsWithTheAwsProviderAndABlankHttpOrLocalUrl() {
        for (String url : new String[] {"", "http://d1234abcd.cloudfront.net/onboard/verify",
            "https://localhost:5173/onboard/verify", "https://127.0.0.1/onboard/verify"}) {
            context.withPropertyValues("crm.onboarding.provider=aws", "crm.onboarding.portal-url=" + url)
                .run(started -> assertThat(started).as(url).hasFailed());
        }
        context.withPropertyValues("crm.onboarding.provider=aws", "crm.onboarding.portal-url=" + CLOUDFRONT)
            .run(started -> assertThat(started).hasNotFailed());
        context.run(started -> assertThat(started).as("the default provider is aws").hasFailed());
    }

    @Test
    void startupWithTheLocalProviderKeepsTheLocalhostDefault() {
        context.withPropertyValues("crm.onboarding.provider=local").run(started -> {
            assertThat(started).hasNotFailed();
            assertThat(started.getBean(OnboardingProperties.class).portalUrl())
                .isEqualTo("http://localhost:5173/onboard/verify");
        });
    }

    private static OnboardingProperties aws(String portalUrl) {
        return new OnboardingProperties("aws", null, null, null, null, null, portalUrl);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(OnboardingProperties.class)
    static class Properties {
    }
}
