package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientmanagement.infrastructure.config.CognitoProperties;
import java.net.URI;
import java.util.Set;
import org.junit.jupiter.api.Test;

class LocalIdentityCatalogTest {

    private final LocalIdentityCatalog catalog = new LocalIdentityCatalog(Scopes.cognito());

    @Test
    void exposesTheAllowlistedPresetsWithUniqueIds() {
        var presets = catalog.list();
        assertThat(presets).isNotEmpty();
        assertThat(presets).extracting(LocalIdentityPreset::id).doesNotHaveDuplicates();
        assertThat(presets).extracting(LocalIdentityPreset::id).contains(
            "agent.active-assigned",
            "agent.active-unassigned",
            "agent.other-entity",
            "agent.suspended",
            "admin",
            "root-admin",
            "scope.missing-read",
            "scope.missing-write",
            "session.expired",
            "session.rejected",
            "auth.dependency-failure",
            "auth.missing-identity",
            "internal.machine",
            "internal.missing-scope"
        );
    }

    @Test
    void grantedAgentCarriesTheConfiguredScopeValues() {
        LocalIdentityPreset preset = catalog.require("agent.active-assigned");
        assertThat(preset.expectation()).isEqualTo(LocalIdentityPreset.Expectation.GRANTED);
        assertThat(preset.scopes()).contains(
            "client-management/clients.read",
            "client-management/clients.write",
            "accounts.read",
            "accounts.write"
        );
        assertThat(preset.kind()).isEqualTo(LocalIdentityPreset.Kind.HUMAN);
    }

    @Test
    void machinePresetsAreSeparateFromHumanScopes() {
        assertThat(catalog.require("internal.machine").scopes()).containsExactly("client-management/internal.access");
        assertThat(catalog.require("internal.machine").kind()).isEqualTo(LocalIdentityPreset.Kind.INTERNAL);
        assertThat(catalog.require("agent.active-assigned").scopes()).doesNotContain("client-management/internal.access");
    }

    @Test
    void unknownPresetsAreEmptyOrThrow() {
        assertThat(catalog.find("nope")).isEmpty();
        assertThat(catalog.find(null)).isEmpty();
        assertThatThrownBy(() -> catalog.require("nope"))
            .isInstanceOf(UnknownLocalIdentityException.class)
            .hasMessageContaining("nope");
    }
}
