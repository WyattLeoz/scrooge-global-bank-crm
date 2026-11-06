package com.scrooge.crm.usermanagement.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ConfiguredTotpExemptionsTest {

    @Test
    void readsACommaSemicolonOrSpaceSeparatedListIgnoringCaseAndPadding() {
        var exempt = new ConfiguredTotpExemptions(
                new TotpExemptionProperties(" Admin@CRM.com; agent1@crm.com ,rootadmin@crm.com\n"));

        assertThat(exempt.exempt("admin@crm.com")).isTrue();
        assertThat(exempt.exempt("AGENT1@crm.com")).isTrue();
        assertThat(exempt.exempt(" rootadmin@crm.com ")).isTrue();
        assertThat(exempt.exempt("someone@crm.com")).isFalse();
        assertThat(exempt.exempt(null)).isFalse();
    }

    @Test
    void anEmptyOrMissingListExemptsNobody() {
        assertThat(new ConfiguredTotpExemptions(new TotpExemptionProperties("")).exempt("admin@crm.com")).isFalse();
        assertThat(new ConfiguredTotpExemptions(new TotpExemptionProperties(null)).exempt("admin@crm.com")).isFalse();
    }
}
