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
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxException;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxOAuthStateRepository;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingSourceService.CalendarState;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingSourceService.FirefliesState;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class MeetingSourceServiceTest {

    static final Instant NOW = Instant.parse("2026-10-01T00:00:00Z");
    static final String CALENDAR = MeetingSourceConnection.GOOGLE_CALENDAR;

    final MailboxConnectionService mailbox = mock(MailboxConnectionService.class);
    final MailboxAuthorizationPort authorization = mock(MailboxAuthorizationPort.class);
    final CredentialCipherPort cipher = mock(CredentialCipherPort.class);
    final MeetingSourceConnectionRepository connections = mock(MeetingSourceConnectionRepository.class);
    final TranscriptPort transcripts = mock(TranscriptPort.class);
    final CalendarPort calendar = mock(CalendarPort.class);
    final MeetingSourceService service = new MeetingSourceService(Clock.fixed(NOW, ZoneOffset.UTC), cipher, mailbox, authorization,
        connections, transcripts, calendar);

    MeetingSourceServiceTest() {
        when(calendar.needsGoogleAccess()).thenReturn(true);
        when(transcripts.needsKey()).thenReturn(true);
        when(cipher.isConfigured()).thenReturn(true);
        when(mailbox.isConfigured()).thenReturn(true);
        when(connections.findByAgentIdAndProviderAndDisconnectedAtIsNull(any(), any())).thenReturn(Optional.empty());
    }

    private void gmailIs(MailboxConnectionService.State state, boolean hasCalendar) {
        when(mailbox.status("agent-1")).thenReturn(new MailboxConnectionService.Status(state, "gmail@example.com", NOW, null));
        when(mailbox.hasScope("agent-1", CalendarPort.SCOPE)).thenReturn(hasCalendar);
    }

    private MeetingSourceConnection calendarConnected() {
        MeetingSourceConnection own = MeetingSourceConnection.connect("agent-1", CALENDAR,
            new CredentialCipherPort.Encrypted("sealed", "k1"), "cal@example.com", null, NOW.minusSeconds(3600));
        when(connections.findByAgentIdAndProviderAndDisconnectedAtIsNull("agent-1", CALENDAR)).thenReturn(Optional.of(own));
        when(cipher.decrypt("sealed", "k1")).thenReturn("refresh-1");
        return own;
    }

    @Test
    void aCalendarConnectionOfItsOwnIsConnected() {
        calendarConnected();
        gmailIs(MailboxConnectionService.State.NOT_CONNECTED, false);

        MeetingSourceService.Calendar status = service.sources("agent-1").calendar();

        assertThat(status.state()).isEqualTo(CalendarState.CONNECTED);
        assertThat(status.accountEmail()).isEqualTo("cal@example.com");
        assertThat(status.connectedAt()).isEqualTo(NOW.minusSeconds(3600));
        assertThat(status.viaGmail()).isFalse();
    }

    @Test
    void aCalendarConnectionGoogleRevokedAsksForAReconnect() {
        calendarConnected().markNeedsReauth();

        assertThat(service.sources("agent-1").calendar().state()).isEqualTo(CalendarState.RECONNECT);
    }

    @Test
    void aGmailGrantThatAlreadyHoldsCalendarStillReportsConnected() {
        gmailIs(MailboxConnectionService.State.CONNECTED, true);

        MeetingSourceService.Calendar status = service.sources("agent-1").calendar();

        assertThat(status.state()).isEqualTo(CalendarState.CONNECTED);
        assertThat(status.accountEmail()).isEqualTo("gmail@example.com");
        assertThat(status.viaGmail()).isTrue();
    }

    @Test
    void gmailWithoutCalendarDoesNotMakeCalendarConnected() {
        gmailIs(MailboxConnectionService.State.CONNECTED, false);

        assertThat(service.sources("agent-1").calendar().state()).isEqualTo(CalendarState.NOT_CONNECTED);
    }

    @Test
    void noConnectionAtAllMeansCalendarIsNotConnected() {
        gmailIs(MailboxConnectionService.State.NOT_CONNECTED, false);

        assertThat(service.sources("agent-1").calendar().state()).isEqualTo(CalendarState.NOT_CONNECTED);
    }

    @Test
    void aDeploymentWithoutGoogleIsNotConfigured() {
        when(mailbox.isConfigured()).thenReturn(false);

        assertThat(service.sources("agent-1").calendar().state()).isEqualTo(CalendarState.NOT_CONFIGURED);
    }

    /** Real mailbox service over stored scopes, so the status and the lookup are shown to agree. */
    @Test
    void storedGmailScopesWithoutCalendarReportNotConnectedForBothStatusAndLookup() {
        MailboxConnectionRepository stored = mock(MailboxConnectionRepository.class);
        when(stored.findByAgentIdAndDisconnectedAtIsNull("agent-1")).thenReturn(Optional.of(MailboxConnection.connect("agent-1",
            "a@example.com", new CredentialCipherPort.Encrypted("sealed", "k1"),
            "https://www.googleapis.com/auth/gmail.readonly https://www.googleapis.com/auth/gmail.send", NOW)));
        when(authorization.isConfigured()).thenReturn(true);
        MailboxConnectionService realMailbox = new MailboxConnectionService(Clock.fixed(NOW, ZoneOffset.UTC), authorization, cipher,
            stored, mock(MailboxOAuthStateRepository.class));
        MeetingSourceService real = new MeetingSourceService(Clock.fixed(NOW, ZoneOffset.UTC), cipher, realMailbox, authorization,
            connections, transcripts, calendar);

        assertThat(real.sources("agent-1").calendar().state()).isEqualTo(CalendarState.NOT_CONNECTED);
        assertThatThrownBy(() -> real.calendarAccessToken("agent-1")).isInstanceOf(MeetingSourceException.NotConnected.class);
    }

    @Test
    void connectingCalendarSavesItAsItsOwnSealedConnection() {
        when(mailbox.spend("state", "binding", "code", MailboxAuthorizationPort.Purpose.CALENDAR)).thenReturn(Optional.of(
            new MailboxConnectionService.Spent("agent-1",
                new MailboxAuthorizationPort.Grant("refresh-1", Set.of(CalendarPort.SCOPE), "work@example.com"))));
        when(cipher.encrypt("refresh-1")).thenReturn(new CredentialCipherPort.Encrypted("sealed", "k1"));

        assertThat(service.completeCalendar("state", "binding", "code")).isTrue();

        ArgumentCaptor<MeetingSourceConnection> saved = ArgumentCaptor.forClass(MeetingSourceConnection.class);
        verify(connections).save(saved.capture());
        assertThat(saved.getValue().accountEmail()).isEqualTo("work@example.com");
        assertThat(saved.getValue().credentialEncrypted()).isEqualTo("sealed");
        verify(mailbox, never()).accessToken(any());
    }

    @Test
    void connectingCalendarAgainReplacesTheLiveConnectionInsteadOfAddingAnother() {
        MeetingSourceConnection own = calendarConnected();
        when(mailbox.spend("state", "binding", "code", MailboxAuthorizationPort.Purpose.CALENDAR)).thenReturn(Optional.of(
            new MailboxConnectionService.Spent("agent-1",
                new MailboxAuthorizationPort.Grant("refresh-2", Set.of(CalendarPort.SCOPE), "other@example.com"))));
        when(cipher.encrypt("refresh-2")).thenReturn(new CredentialCipherPort.Encrypted("sealed-2", "k1"));

        assertThat(service.completeCalendar("state", "binding", "code")).isTrue();

        assertThat(own.accountEmail()).isEqualTo("other@example.com");
        verify(connections, never()).save(any());
    }

    @Test
    void aBadCalendarCallbackSavesNothing() {
        when(mailbox.spend("state", "binding", "code", MailboxAuthorizationPort.Purpose.CALENDAR)).thenReturn(Optional.empty());

        assertThat(service.completeCalendar("state", "binding", "code")).isFalse();

        verify(connections, never()).save(any());
    }

    @Test
    void disconnectingCalendarForgetsItWithoutRevokingTheWholeGoogleGrant() {
        MeetingSourceConnection own = calendarConnected();

        service.disconnectCalendar("agent-1");

        assertThat(own.disconnectedAt()).isEqualTo(NOW);
        verify(authorization, never()).revoke(any());
    }

    @Test
    void theLookupUsesTheCalendarConnectionAndNotGmail() {
        MeetingSourceConnection own = calendarConnected();
        when(authorization.refresh("refresh-1")).thenReturn(new MailboxAuthorizationPort.Access("cal-access", NOW.plusSeconds(3600), null));

        assertThat(service.calendarAccessToken("agent-1")).contains("cal-access");

        verify(mailbox, never()).accessToken(any());
        assertThat(own.lastUsedAt()).isEqualTo(NOW);
    }

    @Test
    void aRotatedCalendarRefreshTokenIsKept() {
        calendarConnected();
        when(authorization.refresh("refresh-1")).thenReturn(new MailboxAuthorizationPort.Access("cal-access", NOW.plusSeconds(3600), "refresh-2"));
        when(cipher.encrypt("refresh-2")).thenReturn(new CredentialCipherPort.Encrypted("sealed-2", "k1"));

        service.calendarAccessToken("agent-1");

        verify(cipher).encrypt("refresh-2");
    }

    @Test
    void whenGoogleRevokesTheCalendarGrantTheAgentIsAskedToReconnect() {
        MeetingSourceConnection own = calendarConnected();
        when(authorization.refresh("refresh-1")).thenThrow(new MailboxException.Revoked(null));

        assertThatThrownBy(() -> service.calendarAccessToken("agent-1")).isInstanceOf(MeetingSourceException.NotConnected.class);

        assertThat(own.needsReauth()).isTrue();
        assertThatThrownBy(() -> service.calendarAccessToken("agent-1")).isInstanceOf(MeetingSourceException.NotConnected.class);
        verify(authorization).refresh("refresh-1");
    }

    @Test
    void googleBeingDownIsNotTreatedAsARevokedGrant() {
        MeetingSourceConnection own = calendarConnected();
        when(authorization.refresh("refresh-1")).thenThrow(new MailboxException.Unavailable("down", null));

        assertThatThrownBy(() -> service.calendarAccessToken("agent-1")).isInstanceOf(MeetingSourceException.Unavailable.class);

        assertThat(own.needsReauth()).isFalse();
    }

    @Test
    void anOlderGmailGrantThatHoldsCalendarIsStillUsedForTheLookup() {
        gmailIs(MailboxConnectionService.State.CONNECTED, true);
        when(mailbox.accessToken("agent-1")).thenReturn("gmail-access");

        assertThat(service.calendarAccessToken("agent-1")).contains("gmail-access");
    }

    @Test
    void aCalendarTokenIsRefusedWhenNothingGrantsIt() {
        gmailIs(MailboxConnectionService.State.CONNECTED, false);

        assertThatThrownBy(() -> service.calendarAccessToken("agent-1")).isInstanceOf(MeetingSourceException.NotConnected.class);
    }

    @Test
    void firefliesIsNotConnectedUntilAKeyIsSaved() {
        gmailIs(MailboxConnectionService.State.NOT_CONNECTED, false);

        assertThat(service.sources("agent-1").fireflies().state()).isEqualTo(FirefliesState.NOT_CONNECTED);
    }

    @Test
    void realSourcesAreNotBuiltIn() {
        gmailIs(MailboxConnectionService.State.CONNECTED, true);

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

        MeetingSourceService.Fireflies status = service.connectFireflies("agent-1", " good-key ");

        assertThat(status.state()).isEqualTo(FirefliesState.CONNECTED);
        assertThat(status.accountEmail()).isEqualTo("agent@example.com");
        verify(connections).save(any(MeetingSourceConnection.class));
    }

    @Test
    void theSavedKeyIsOpenedOnlyForTheCallingAgentAndRecordsTheUse() {
        MeetingSourceConnection saved = MeetingSourceConnection.connect("agent-1", new CredentialCipherPort.Encrypted("sealed", "k1"),
            "agent@example.com", "Ryan Lim", NOW.minusSeconds(60));
        when(connections.findByAgentIdAndProviderAndDisconnectedAtIsNull("agent-1", "FIREFLIES")).thenReturn(Optional.of(saved));
        when(cipher.decrypt("sealed", "k1")).thenReturn("good-key");

        assertThat(service.firefliesAccess("agent-1").key()).isEqualTo("good-key");
        assertThat(saved.lastUsedAt()).isEqualTo(NOW);
        assertThatThrownBy(() -> service.firefliesAccess("agent-2")).isInstanceOf(MeetingSourceException.NotConnected.class);
    }
}
