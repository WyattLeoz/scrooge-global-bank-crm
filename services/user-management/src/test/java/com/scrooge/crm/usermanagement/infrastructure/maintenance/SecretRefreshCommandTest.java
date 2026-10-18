package com.scrooge.crm.usermanagement.infrastructure.maintenance;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.bootstrap.RootBootstrapEmailPort;
import com.scrooge.crm.usermanagement.domain.VerificationSecretPort;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.DefaultApplicationArguments;

class SecretRefreshCommandTest {
    private final VerificationSecretPort verification = Mockito.mock(VerificationSecretPort.class);
    private final RootBootstrapEmailPort root = Mockito.mock(RootBootstrapEmailPort.class);
    private final SecretRefreshCommand command = new SecretRefreshCommand(verification, root);
    @Test void itRefreshesBothConfiguredSecretsWithoutArguments() throws Exception {
        when(verification.verificationSecret()).thenReturn(new byte[] {1}); when(root.rootEmails()).thenReturn(java.util.List.of("root@example.test"));
        command.run(new DefaultApplicationArguments());
        verify(verification).verificationSecret(); verify(root).rootEmails();
    }
    @Test void itRefusesArguments() {
        assertThatThrownBy(() -> command.run(new DefaultApplicationArguments("--anything=value"))).isInstanceOf(IllegalArgumentException.class);
    }
}
