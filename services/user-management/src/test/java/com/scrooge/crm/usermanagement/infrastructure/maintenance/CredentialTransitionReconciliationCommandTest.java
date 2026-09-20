package com.scrooge.crm.usermanagement.infrastructure.maintenance;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

import com.scrooge.crm.usermanagement.domain.credential.CredentialTransitionReconciliationService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.DefaultApplicationArguments;

class CredentialTransitionReconciliationCommandTest {
    private final CredentialTransitionReconciliationService reconciliations = Mockito.mock(CredentialTransitionReconciliationService.class);
    private final CredentialTransitionReconciliationCommand command = new CredentialTransitionReconciliationCommand(reconciliations);

    @Test
    void itAcceptsExactlyOneStableUserIdentifier() throws Exception {
        UUID userId = UUID.randomUUID();

        command.run(new DefaultApplicationArguments("--user-id=" + userId));

        verify(reconciliations).reconcile(eq(userId), any());
    }

    @Test
    void itRefusesMissingMalformedAndRepeatedUserIdentifiers() {
        assertThatThrownBy(() -> command.run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> command.run(new DefaultApplicationArguments("--user-id=not-a-uuid")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> command.run(new DefaultApplicationArguments("--user-id=" + UUID.randomUUID(),
                "--user-id=" + UUID.randomUUID())))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
