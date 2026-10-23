package com.scrooge.crm.engagementoutreach.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.domain.access.AuthorizationDecision;
import com.scrooge.crm.engagementoutreach.domain.access.AuthorizationPort;
import com.scrooge.crm.engagementoutreach.domain.access.AuthorizationRequest;
import com.scrooge.crm.engagementoutreach.domain.access.CallerIdentity;
import com.scrooge.crm.engagementoutreach.domain.access.Role;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.IntegrationClients;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Mode selection: no mode means no startup, and demo mode wires the roster adapter. */
class AuthorizationAdapterConfigTest {

    private static final String MAYA = "a1111111-1111-4111-8111-111111111111";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(AuthorizationAdapterConfig.class);

    @Test
    void refusesToStartWithoutAMode() {
        runner.run(context -> assertThat(context).hasFailed()
                .getFailure().rootCause().hasMessageContaining("crm.outreach.mode must be set"));
    }

    @Test
    void refusesToStartWithAnUnknownMode() {
        runner.withPropertyValues("crm.outreach.mode=live").run(context -> assertThat(context).hasFailed());
    }

    @Test
    void demoModeAnswersFromTheRoster() {
        runner.withPropertyValues(
                        "crm.outreach.mode=demo",
                        "crm.outreach.demo.roster[0].subject=" + MAYA,
                        "crm.outreach.demo.roster[0].role=AGENT")
                .run(context -> {
                    AuthorizationPort port = context.getBean(AuthorizationPort.class);

                    assertThat(port.authorize(request(MAYA)))
                            .isEqualTo(new AuthorizationDecision.Granted(new CallerIdentity(MAYA, Role.AGENT)));
                    assertThat(port.authorize(request("e5555555-5555-4555-8555-555555555555")))
                            .isInstanceOf(AuthorizationDecision.Denied.class);
                });
    }

    @Test
    void integratedModeRefusesToStartWithoutItsSettings() {
        runner.withUserConfiguration(IntegrationClients.class)
                .withPropertyValues("crm.outreach.mode=integrated")
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().rootCause().hasMessageContaining("crm.outreach.integration"));
    }

    private static AuthorizationRequest request(String subject) {
        return new AuthorizationRequest(subject, "origin-jti", Instant.now(), true);
    }
}
