package com.scrooge.crm.usermanagement.infrastructure.secretsmanager;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SecretsManagerRootBootstrapEmailAdapterTest {

    @Test
    void aSingleEmailStillWorks() {
        assertThat(SecretsManagerRootBootstrapEmailAdapter.parse("root@example.test")).containsExactly("root@example.test");
    }

    @Test
    void severalEmailsMaybeSeparatedByCommasSemicolonsOrNewLines() {
        assertThat(SecretsManagerRootBootstrapEmailAdapter.parse(" a@example.test, b@example.test;\nc@example.test \n"))
                .containsExactly("a@example.test", "b@example.test", "c@example.test");
    }

    @Test
    void duplicatesAreDroppedIgnoringCase() {
        assertThat(SecretsManagerRootBootstrapEmailAdapter.parse("A@example.test, a@example.test, b@example.test"))
                .containsExactly("A@example.test", "b@example.test");
    }

    @Test
    void blankOrMissingValuesGiveNoEmails() {
        assertThat(SecretsManagerRootBootstrapEmailAdapter.parse("  ,  ")).isEmpty();
        assertThat(SecretsManagerRootBootstrapEmailAdapter.parse(null)).isEmpty();
    }
}
