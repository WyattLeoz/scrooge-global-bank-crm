package com.scrooge.crm.usermanagement.infrastructure.maintenance;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;

import com.scrooge.crm.usermanagement.domain.bootstrap.RootBootstrapService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.DefaultApplicationArguments;

import static org.mockito.Mockito.when;

class RootBootstrapCommandTest {

    private final RootBootstrapService roots = Mockito.mock(RootBootstrapService.class);
    private final com.scrooge.crm.usermanagement.domain.user.StaffSeedService staff =
            Mockito.mock(com.scrooge.crm.usermanagement.domain.user.StaffSeedService.class);
    private final RootBootstrapCommand command = new RootBootstrapCommand(roots, staff);

    @Test
    void runsWithoutArgumentsAndDelegatesToThePrivateBootstrapService() throws Exception {
        when(roots.bootstrap()).thenReturn(java.util.List.of(UUID.randomUUID()));

        command.run(new DefaultApplicationArguments());

        verify(roots).bootstrap();
        verify(staff).seed();
    }

    @Test
    void rejectsAnyCommandArgument() {
        assertThatThrownBy(() -> command.run(new DefaultApplicationArguments("--email=root@example.test")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("accepts no arguments");
    }
}
