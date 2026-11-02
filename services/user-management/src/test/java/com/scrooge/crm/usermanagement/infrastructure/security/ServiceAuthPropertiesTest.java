package com.scrooge.crm.usermanagement.infrastructure.security;

import static com.scrooge.crm.usermanagement.infrastructure.security.ServiceAuthFixtures.HUMAN_CLIENT;
import static com.scrooge.crm.usermanagement.infrastructure.security.ServiceAuthFixtures.INTERNAL_SCOPE;
import static com.scrooge.crm.usermanagement.infrastructure.security.ServiceAuthFixtures.ISSUER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.scrooge.crm.usermanagement.domain.bootstrap.CallingService;
import java.net.URI;
import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

/**
 * Startup checks on the token-validation settings.
 *
 * <p>Each rejected case would otherwise fail silently at runtime in one of two expensive
 * directions: a correctly minted token refused on every protected request, or two callers
 * indistinguishable because they share a client.
 */
class ServiceAuthPropertiesTest {

    private static ServiceAuthProperties withMachineClients(Map<CallingService, String> machineClients) {
        return new ServiceAuthProperties(URI.create(ISSUER), HUMAN_CLIENT, INTERNAL_SCOPE, machineClients);
    }

    @Test
    void outreachIsOptionalAndBlankRegistrationRemainsDenied() {
        var clients = new EnumMap<>(ServiceAuthFixtures.machineClients());
        assertThat(withMachineClients(clients).callingServiceFor("outreach")).isEmpty();
        clients.put(CallingService.OUTREACH_SERVICE, "");
        assertThat(withMachineClients(clients).machineClients()).doesNotContainKey(CallingService.OUTREACH_SERVICE);
        clients.put(CallingService.OUTREACH_SERVICE, "outreach");
        assertThat(withMachineClients(clients).callingServiceFor("outreach")).contains(CallingService.OUTREACH_SERVICE);
        clients.put(CallingService.OUTREACH_SERVICE, HUMAN_CLIENT);
        assertThatIllegalArgumentException().isThrownBy(() -> withMachineClients(clients));
        clients.put(CallingService.OUTREACH_SERVICE, ServiceAuthFixtures.CLIENT_SERVICE_CLIENT);
        assertThatIllegalArgumentException().isThrownBy(() -> withMachineClients(clients));
    }

    @Test
    void caseAndLakeAreOptionalAndNeedTheirOwnClients() {
        var clients = new EnumMap<>(ServiceAuthFixtures.machineClients());
        assertThat(withMachineClients(clients).machineClients())
                .doesNotContainKeys(CallingService.CASE_SERVICE, CallingService.LAKE_AGENT);
        clients.put(CallingService.CASE_SERVICE, " ");
        clients.put(CallingService.LAKE_AGENT, "");
        assertThat(withMachineClients(clients).machineClients())
                .doesNotContainKeys(CallingService.CASE_SERVICE, CallingService.LAKE_AGENT);
        clients.put(CallingService.CASE_SERVICE, "case");
        clients.put(CallingService.LAKE_AGENT, "lake");
        assertThat(withMachineClients(clients).callingServiceFor("case")).contains(CallingService.CASE_SERVICE);
        assertThat(withMachineClients(clients).callingServiceFor("lake")).contains(CallingService.LAKE_AGENT);
        clients.put(CallingService.LAKE_AGENT, "case");
        assertThatIllegalArgumentException().isThrownBy(() -> withMachineClients(clients))
                .withMessageContaining("share");
        clients.put(CallingService.LAKE_AGENT, HUMAN_CLIENT);
        assertThatIllegalArgumentException().isThrownBy(() -> withMachineClients(clients))
                .withMessageContaining("human");
    }

    @Test
    void bindsFromKebabCaseConfigurationKeys() {
        Map<String, String> source = Map.of(
                "crm.service-auth.issuer-uri", ISSUER,
                "crm.service-auth.human-client-id", HUMAN_CLIENT,
                "crm.service-auth.internal-scope", INTERNAL_SCOPE,
                "crm.service-auth.machine-clients.client-service", "a",
                "crm.service-auth.machine-clients.account-service", "b",
                "crm.service-auth.machine-clients.transaction-service", "c");

        ServiceAuthProperties bound = new Binder(new MapConfigurationPropertySource(source))
                .bind("crm.service-auth", ServiceAuthProperties.class)
                .get();

        assertThat(bound.callingServiceFor("a")).contains(CallingService.CLIENT_SERVICE);
        assertThat(bound.callingServiceFor("b")).contains(CallingService.ACCOUNT_SERVICE);
        assertThat(bound.callingServiceFor("c")).contains(CallingService.TRANSACTION_SERVICE);
        assertThat(bound.isHumanClient(HUMAN_CLIENT)).isTrue();
    }

    @Test
    void theJwksLocationIsDerivedFromTheIssuer() {
        ServiceAuthProperties withTrailingSlash = new ServiceAuthProperties(
                URI.create(ISSUER + "/"), HUMAN_CLIENT, INTERNAL_SCOPE, ServiceAuthFixtures.machineClients());

        assertThat(ServiceAuthFixtures.properties().jwkSetUri()).hasToString(ISSUER + "/.well-known/jwks.json");
        assertThat(withTrailingSlash.jwkSetUri()).hasToString(ISSUER + "/.well-known/jwks.json");
    }

    @Test
    void anUnknownClientMapsToNoServiceAndIsNotHuman() {
        ServiceAuthProperties auth = ServiceAuthFixtures.properties();

        assertThat(auth.callingServiceFor("some-other-client")).isEmpty();
        assertThat(auth.isHumanClient("some-other-client")).isFalse();
        assertThat(auth.callingServiceFor(HUMAN_CLIENT)).isEmpty();
    }

    @Test
    void everyCallingServiceNeedsItsOwnMachineClient() {
        Map<CallingService, String> missingOne = new EnumMap<>(ServiceAuthFixtures.machineClients());
        missingOne.remove(CallingService.TRANSACTION_SERVICE);

        assertThatIllegalArgumentException().isThrownBy(() -> withMachineClients(missingOne))
                .withMessageContaining("TRANSACTION_SERVICE");
    }

    @Test
    void twoServicesCannotShareAMachineClient() {
        Map<CallingService, String> shared = new EnumMap<>(ServiceAuthFixtures.machineClients());
        shared.put(CallingService.ACCOUNT_SERVICE, ServiceAuthFixtures.CLIENT_SERVICE_CLIENT);

        assertThatIllegalArgumentException().isThrownBy(() -> withMachineClients(shared))
                .withMessageContaining("share");
    }

    @Test
    void theHumanClientCannotAlsoBeAMachineClient() {
        Map<CallingService, String> reused = new EnumMap<>(ServiceAuthFixtures.machineClients());
        reused.put(CallingService.CLIENT_SERVICE, HUMAN_CLIENT);

        assertThatIllegalArgumentException().isThrownBy(() -> withMachineClients(reused))
                .withMessageContaining("human");
    }

    @Test
    void aBlankMachineClientIsRejected() {
        Map<CallingService, String> blank = new EnumMap<>(ServiceAuthFixtures.machineClients());
        blank.put(CallingService.CLIENT_SERVICE, " ");

        assertThatIllegalArgumentException().isThrownBy(() -> withMachineClients(blank));
    }

    @Test
    void aBlankHumanClientIsRejected() {
        assertThatIllegalArgumentException().isThrownBy(() -> new ServiceAuthProperties(
                URI.create(ISSUER), " ", INTERNAL_SCOPE, ServiceAuthFixtures.machineClients()));
    }

    @Test
    void anIssuerThatIsNotHttpsIsRejected() {
        assertThatIllegalArgumentException().isThrownBy(() -> new ServiceAuthProperties(
                URI.create("http://cognito-idp.ap-southeast-1.amazonaws.com/pool"), HUMAN_CLIENT, INTERNAL_SCOPE,
                ServiceAuthFixtures.machineClients()));
    }

    @Test
    void aScopeConfiguredWithTheAuthorityPrefixIsRejected() {
        assertThatIllegalArgumentException().isThrownBy(() -> new ServiceAuthProperties(
                URI.create(ISSUER), HUMAN_CLIENT, "SCOPE_" + INTERNAL_SCOPE, ServiceAuthFixtures.machineClients()));
    }
}
