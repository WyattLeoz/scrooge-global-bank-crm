package com.scrooge.crm.clientmanagement.infrastructure.usermanagement;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class SharedAuditContractConfigurationTest {

    @Test
    void clientCanonicalFixtureMatchesTheOwnerFixture() throws IOException {
        String producer = Files.readString(Path.of("src/test/resources/contracts/audit/client-updated.json"));
        String owner = Files.readString(
            Path.of("../user-management/src/test/resources/contracts/audit/client-updated.json"));
        assertThat(producer).isEqualTo(owner);
    }

    @Test
    void deployedRegistrationsRequestOnlyTheAuditWriteAndReadScopes() throws IOException {
        for (String profile : new String[] {"local", "prod"}) {
            String configuration = Files.readString(Path.of("src/main/resources/application-" + profile + ".yml"));
            assertThat(configuration)
                .contains("user-management-audit:")
                .contains("scope: user-management/audit-events.write,user-management/audit-events.read");
        }
    }

    @Test
    void clientNoLongerReachesTheAuditTableDirectly() throws IOException {
        String pom = Files.readString(Path.of("pom.xml"));
        String configuration = Files.readString(Path.of("src/main/resources/application.yml"));
        String dataStack = Files.readString(Path.of("../../infra/legal-entity-data-stack.yaml"));
        String appStack = Files.readString(Path.of("../../infra/legal-entity-app-stack.yaml"));
        assertThat(pom).doesNotContain("<artifactId>dynamodb</artifactId>");
        assertThat(configuration).doesNotContain("dynamodb", "DYNAMODB");
        assertThat(dataStack).doesNotContain("dynamodb:");
        assertThat(appStack).doesNotContain("CRM_DYNAMODB");
    }
}
