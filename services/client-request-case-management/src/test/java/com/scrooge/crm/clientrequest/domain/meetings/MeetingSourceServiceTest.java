package com.scrooge.crm.clientrequest.domain.meetings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.mailbox.CredentialCipherPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxAuthorizationPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxConnection;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxConnectionRepository;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxConnectionService;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxOAuthStateRepository;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingSourceService.CalendarState;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingSourceService.FirefliesState;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class MeetingSourceServiceTest {

    static final Instant NOW = Instant.parse("2026-10-01T00:00:00Z");

    final MailboxConnectionService mailbox = mock(MailboxConnectionService.class);
    final CredentialCipherPort cipher = mock(CredentialCipherPort.class);
    final MeetingSourceConnectionRepository connections = mock(MeetingSourceConnectionRepository.class);
    final TranscriptPort transcripts = mock(TranscriptPort.class);
    final CalendarPort calendar = mock(CalendarPort.class);
    final MeetingSourceService service = new MeetingSourceService(Clock.fixed(NOW, ZoneOffset.UTC), cipher, mailbox, connections,
        transcripts, calendar);

    MeetingSourceServiceTest() {
        when(calendar.needsGoogleAccess()).thenReturn(true);
        when(transcripts.needsKey()).thenReturn(true);
        when(cipher.isConfigured()).thenReturn(true);
        when(mailbox.isConfigured()).thenReturn(true);
    }

    private void gmailIs(MailboxConnectionService.State state, boolean hasCalendar) {
        when(mailbox.status("agent-1")).thenReturn(new MailboxConnectionService.Status(state, "a@example.com", NOW, null));
        when(mailbox.hasScope("agent-1", CalendarPort.SCOPE)).thenReturn(hasCalendar);
    }

    @Test
    void calendarIsConnectedOnlyWhenThePermissionWasGranted() {
        gmailIs(MailboxConnectionService.State.CONNECTED, true);

        assertThat(service.sources("agent-1").calendar()).isEqualTo(CalendarState.CONNECTED);
    }

    @Test
    void aGmailConnectionWithoutCalendarAsksForAReconnect() {
        gmailIs(MailboxConnectionService.State.CONNECTED, false);

        assertThat(service.sources("agent-1").calendar()).isEqualTo(CalendarState.RECONNECT_FOR_CALENDAR);
    }

    @Test
    void aGmailConnectionThatNeedsReauthAsksForAReconnect() {
        gmailIs(MailboxConnectionService.State.NEEDS_REAUTH, false);

        assertThat(service.sources("agent-1").calendar()).isEqualTo(CalendarState.RECONNECT_FOR_CALENDAR);
    }

    /** Real mailbox service over stored scopes, so the status and the lookup are shown to use the same test. */
    @Test
    void storedScopesWithoutCalendarReportReconnectForBothStatusAndLookup() {
        MailboxConnectionRepository stored = mock(MailboxConnectionRepository.class);
        when(stored.findByAgentIdAndDisconnectedAtIsNull("agent-1")).thenReturn(Optional.of(MailboxConnection.connect("agent-1",
            "a@example.com", new CredentialCipherPort.Encrypted("sealed", "k1"),
            "https://www.googleapis.com/auth/gmail.readonly https://www.googleapis.com/auth/gmail.send", NOW)));
        MailboxAuthorizationPort authorization = mock(MailboxAuthorizationPort.class);
        when(authorization.isConfigured()).thenReturn(true);
        MailboxConnectionService realMailbox = new MailboxConnectionService(Clock.fixed(NOW, ZoneOffset.UTC), authorization, cipher,
            stored, mock(MailboxOAuthStateRepository.class));
        MeetingSourceService real = new MeetingSourceService(Clock.fixed(NOW, ZoneOffset.UTC), cipher, realMailbox, connections,
            transcripts, calendar);

        assertThat(real.sources("agent-1").calendar()).isEqualTo(CalendarState.RECONNECT_FOR_CALENDAR);
        assertThatThrownBy(() -> real.calendarAccessToken("agent-1")).isInstanceOf(MeetingSourceException.NotConnected.class);
    }

    @Test
    void noGmailConnectionMeansCalendarIsNotConnected() {
        gmailIs(MailboxConnectionService.State.NOT_CONNECTED, false);

        assertThat(service.sources("agent-1").calendar()).isEqualTo(CalendarState.NOT_CONNECTED);
    }

    @Test
    void aDeploymentWithoutGoogleIsNotConfigured() {
        when(mailbox.isConfigured()).thenReturn(false);

        assertThat(service.sources("agent-1").calendar()).isEqualTo(CalendarState.NOT_CONFIGURED);
    }

    @Test
    void firefliesIsNotConnectedUntilAKeyIsSaved() {
        when(connections.findByAgentIdAndProviderAndDisconnectedAtIsNull("agent-1", "FIREFLIES")).thenReturn(Optional.empty());
        gmailIs(MailboxConnectionService.State.NOT_CONNECTED, false);

        assertThat(service.sources("agent-1").fireflies().state()).isEqualTo(FirefliesState.NOT_CONNECTED);
    }

    @Test
    void realSourcesAreNotBuiltIn() {
        gmailIs(MailboxConnectionService.State.CONNECTED, true);
        when(connections.findByAgentIdAndProviderAndDisconnectedAtIsNull("agent-1", "FIREFLIES")).thenReturn(Optional.empty());

        assertThat(service.sources("agent-1").builtIn()).isFalse();
    }

    @Test
    void theSeedProviderIsBuiltIn() {
        when(transcripts.needsKey()).thenReturn(false);
        when(transcripts.account(null)).thenReturn(new TranscriptPort.Account("rm@example.com", "Relationship Manager"));
        when(calendar.needsGoogleAccess()).thenReturn(false);

        assertThat(service.sources("agent-1").builtIn()).isTrue();
    }

    @Test
    void aKeyFirefliesRefusesIsNeverSaved() {
        when(transcripts.account("bad-key")).thenThrow(new MeetingSourceException.Rejected("no", null));

        assertThatThrownBy(() -> service.connectFireflies("agent-1", "bad-key")).isInstanceOf(MeetingSourceException.Rejected.class);

        verify(cipher, never()).encrypt(any());
        verify(connections, never()).save(any());
    }

    @Test
    void aVerifiedKeyIsSavedSealed() {
        when(transcripts.account("good-key")).thenReturn(new TranscriptPort.Account("agent@example.com", "Ryan Lim"));
        when(cipher.encrypt("good-key")).thenReturn(new CredentialCipherPort.Encrypted("sealed", "k1"));
        when(connections.findByAgentIdAndProviderAndDisconnectedAtIsNull("agent-1", "FIREFLIES")).thenReturn(Optional.empty());

        MeetingSourceService.Fireflies status = service.connectFireflies("agent-1", " good-key ");

        assertThat(status.state()).isEqualTo(FirefliesState.CONNECTED);
        assertThat(status.accountEmail()).isEqualTo("agent@example.com");
        verify(connections).save(any(MeetingSourceConnection.class));
    }

    @Test
    void theSavedKeyIsOpenedOnlyForTheCallingAgent() {
        MeetingSourceConnection saved = MeetingSourceConnection.connect("agent-1", new CredentialCipherPort.Encrypted("sealed", "k1"),
            "agent@example.com", "Ryan Lim", NOW);
        when(connections.findByAgentIdAndProviderAndDisconnectedAtIsNull("agent-1", "FIREFLIES")).thenReturn(Optional.of(saved));
        when(cipher.decrypt("sealed", "k1")).thenReturn("good-key");

        assertThat(service.firefliesAccess("agent-1").key()).isEqualTo("good-key");
        assertThatThrownBy(() -> service.firefliesAccess("agent-2")).isInstanceOf(MeetingSourceException.NotConnected.class);
    }

    @Test
    void aCalendarTokenIsRefusedWithoutThePermission() {
        gmailIs(MailboxConnectionService.State.CONNECTED, false);

        assertThatThrownBy(() -> service.calendarAccessToken("agent-1")).isInstanceOf(MeetingSourceException.NotConnected.class);
    }

    @Test
    void aCalendarTokenIsMintedWithThePermission() {
        gmailIs(MailboxConnectionService.State.CONNECTED, true);
        when(mailbox.accessToken("agent-1")).thenReturn("access-1");

        assertThat(service.calendarAccessToken("agent-1")).contains("access-1");
    }
}