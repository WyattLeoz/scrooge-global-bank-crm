package com.scrooge.crm.clientrequest.domain.mailbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.AuditTrail;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Connecting and disconnecting Gmail are audited as the agent's own actions, with no address or token. */
class MailboxConnectionAuditTest {

    private static final Instant NOW = Instant.parse("2026-11-03T02:00:00Z");

    private final MailboxAuthorizationPort authorization = mock(MailboxAuthorizationPort.class);
    private final CredentialCipherPort cipher = mock(CredentialCipherPort.class);
    private final MailboxConnectionRepository connections = mock(MailboxConnectionRepository.class);
    private final MailboxOAuthStateRepository states = mock(MailboxOAuthStateRepository.class);
    private final AuditTrail audit = mock(AuditTrail.class);
    private final MailboxConnectionService service =
        new MailboxConnectionService(Clock.fixed(NOW, ZoneOffset.UTC), authorization, cipher, connections, states, audit);

    @Test
    void aCompletedConnectionIsAudited() throws Exception {
        when(states.consume(sha256("state"), MailboxAuthorizationPort.Purpose.GMAIL, NOW)).thenReturn(1);
        when(states.findByStateHash(sha256("state"))).thenReturn(Optional.of(new MailboxOAuthState(sha256("state"), "agent-1",
            sha256("binding"), new CredentialCipherPort.Encrypted("sealed-verifier", "k1"), MailboxAuthorizationPort.Purpose.GMAIL, NOW,
            NOW.plusSeconds(600))));
        when(cipher.decrypt("sealed-verifier", "k1")).thenReturn("verifier");
        when(authorization.exchangeCode("code", "verifier", MailboxAuthorizationPort.Purpose.GMAIL))
            .thenReturn(new MailboxAuthorizationPort.Grant("refresh", Set.of("gmail"), "maya@bank.example"));
        when(cipher.encrypt(anyString())).thenReturn(new CredentialCipherPort.Encrypted("sealed", "k1"));
        when(connections.findByAgentIdAndDisconnectedAtIsNull("agent-1")).thenReturn(Optional.empty());

        assertThat(service.complete("state", "binding", "code")).isTrue();

        verify(audit).agentAction(AuditTrail.MAILBOX_CONNECTED, "agent-1");
    }

    @Test
    void aBadCallbackIsNotAudited() {
        when(states.consume(any(), eq(MailboxAuthorizationPort.Purpose.GMAIL), any())).thenReturn(0);

        assertThat(service.complete("state", "binding", "code")).isFalse();

        verifyNoInteractions(audit);
    }

    @Test
    void disconnectingIsAuditedAndDisconnectingNothingIsNot() {
        MailboxConnection live = MailboxConnection.connect("agent-1", "maya@bank.example",
            new CredentialCipherPort.Encrypted("sealed", "k1"), "gmail", NOW);
        when(connections.findByAgentIdAndDisconnectedAtIsNull("agent-1")).thenReturn(Optional.of(live));
        when(connections.findByAgentIdAndDisconnectedAtIsNull("agent-2")).thenReturn(Optional.empty());

        service.disconnect("agent-1");
        service.disconnect("agent-2");

        verify(audit).agentAction(AuditTrail.MAILBOX_DISCONNECTED, "agent-1");
        verify(audit, org.mockito.Mockito.never()).agentAction(AuditTrail.MAILBOX_DISCONNECTED, "agent-2");
    }

    private static String sha256(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }
}
