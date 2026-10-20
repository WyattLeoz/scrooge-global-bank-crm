package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class LocalDatabaseGuardTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

    @Test
    void allowsTheDedicatedValidationDatabase() {
        when(jdbc.queryForObject("SELECT current_database()", String.class)).thenReturn("client_management_validation");
        assertThatCode(() -> guard(true, "client_management_validation").requireDedicatedValidationDatabase())
            .doesNotThrowAnyException();
    }

    @Test
    void refusesAnyOtherDatabase() {
        when(jdbc.queryForObject("SELECT current_database()", String.class)).thenReturn("client_management");
        assertThatThrownBy(() -> guard(true, "client_management_validation").requireDedicatedValidationDatabase())
            .isInstanceOf(LocalDatabaseOperationRefusedException.class)
            .hasMessageContaining("client_management");
    }

    @Test
    void refusesWhenTheProfileIsNotEnabled() {
        assertThatThrownBy(() -> guard(false, "client_management_validation").requireDedicatedValidationDatabase())
            .isInstanceOf(LocalDatabaseOperationRefusedException.class);
    }

    private LocalDatabaseGuard guard(boolean enabled, String database) {
        return new LocalDatabaseGuard(jdbc, new LocalConsoleProperties(enabled, "local", database, "SYNTHETIC-DEMO-ONLY"));
    }
}
