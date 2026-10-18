package com.scrooge.crm.usermanagement.infrastructure.secretsmanager;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.usermanagement.domain.user.NewUser;
import com.scrooge.crm.usermanagement.domain.user.Role;
import java.util.List;
import org.junit.jupiter.api.Test;

class SecretsManagerStaffSeedAdapterTest {

    @Test
    void readsOneAccountPerLineWithOptionalNames() {
        List<NewUser> staff = SecretsManagerStaffSeedAdapter.parse("""
                # test accounts
                demo.user+agent@example.com, AGENT
                demo.user+admin@example.com, admin, Ada Lovelace

                """);

        assertThat(staff).extracting(NewUser::email).containsExactly("demo.user+agent@example.com", "demo.user+admin@example.com");
        assertThat(staff).extracting(NewUser::role).containsExactly(Role.AGENT, Role.ADMIN);
        assertThat(staff.get(0).name().firstName()).isEqualTo("demo.user+agent");
        assertThat(staff.get(0).name().lastName()).isEqualTo("Agent");
        assertThat(staff.get(1).name().firstName()).isEqualTo("Ada");
        assertThat(staff.get(1).name().lastName()).isEqualTo("Lovelace");
    }

    @Test
    void rootsUnknownRolesAndBadLinesAreSkipped() {
        assertThat(SecretsManagerStaffSeedAdapter.parse("""
                boss@example.test, ROOT_ADMIN
                someone@example.test, MANAGER
                not-an-email, AGENT
                justanemail@example.test
                ok@example.test, AGENT
                """)).extracting(NewUser::email).containsExactly("ok@example.test");
    }

    @Test
    void duplicatesIgnoringCaseKeepTheFirst() {
        assertThat(SecretsManagerStaffSeedAdapter.parse("A@example.test, AGENT\na@example.test, ADMIN"))
                .extracting(NewUser::role).containsExactly(Role.AGENT);
    }

    @Test
    void emptyOrMissingMeansNoStaff() {
        assertThat(SecretsManagerStaffSeedAdapter.parse(null)).isEmpty();
        assertThat(SecretsManagerStaffSeedAdapter.parse("\n# nothing\n")).isEmpty();
    }
}
