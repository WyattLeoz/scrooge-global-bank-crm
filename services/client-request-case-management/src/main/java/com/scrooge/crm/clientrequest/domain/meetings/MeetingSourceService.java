package com.scrooge.crm.clientrequest.domain.meetings;

import com.scrooge.crm.clientrequest.domain.mailbox.CredentialCipherPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxConnectionService;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxException;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Where an agent's meetings come from: their Google Calendar, through the Gmail connection, and their
 * own Fireflies API key, sealed with the same cipher as Gmail tokens. Neither is shared between agents.
 */
@Service
public class MeetingSourceService {

    private final Clock clock;
    private final CredentialCipherPort cipher;
    private final MailboxConnectionService mailbox;
    private final MeetingSourceConnectionRepository connections;
    private final TranscriptPort transcripts;
    private final CalendarPort calendar;

    public MeetingSourceService(Clock clock, CredentialCipherPort cipher, MailboxConnectionService mailbox,
                                MeetingSourceConnectionRepository connections, TranscriptPort transcripts, CalendarPort calendar) {
        this.clock = clock;
        this.cipher = cipher;
        this.mailbox = mailbox;
        this.connections = connections;
        this.transcripts = transcripts;
        this.calendar = calendar;
    }

    public enum CalendarState { NOT_CONFIGURED, NOT_CONNECTED, RECONNECT_FOR_CALENDAR, CONNECTED }

    public enum FirefliesState { NOT_CONFIGURED, NOT_CONNECTED, CONNECTED }

    public record Fireflies(FirefliesState state, String accountEmail, Instant connectedAt) {
    }

    /** {@code builtIn} is true when bundled example meetings stand in for Google Calendar and Fireflies. */
    public record Sources(CalendarState calendar, Fireflies fireflies, boolean builtIn) {
    }

    /** A saved key, opened for one call, with the account it belongs to. Never logged or returned to a client. */
    public record FirefliesAccess(String key, String accountEmail, String accountName) {

        @Override
        public String toString() {
            return "FirefliesAccess[<redacted>]";
        }
    }

    @Transactional(readOnly = true)
    public Sources sources(String agentId) {
        return new Sources(calendarState(agentId), firefliesStatus(agentId), !transcripts.needsKey());
    }

    /** Verifies the key with Fireflies, then saves it sealed. A key Fireflies refuses is never saved. */
    @Transactional
    public Fireflies connectFireflies(String agentId, String apiKey) {
        if (!cipher.isConfigured()) {
            throw new MeetingSourceException.NotConnected("Saving a Fireflies key is not set up for this deployment");
        }
        TranscriptPort.Account account = transcripts.account(apiKey.strip());
        CredentialCipherPort.Encrypted sealed = cipher.encrypt(apiKey.strip());
        Instant now = clock.instant();
        connections.findByAgentIdAndProviderAndDisconnectedAtIsNull(agentId, CaseMeetingNote.FIREFLIES).ifPresentOrElse(
            existing -> existing.replace(sealed, account.email(), account.name(), now),
            () -> connections.save(MeetingSourceConnection.connect(agentId, sealed, account.email(), account.name(), now)));
        return new Fireflies(FirefliesState.CONNECTED, account.email(), now);
    }

    @Transactional
    public void disconnectFireflies(String agentId) {
        connections.findByAgentIdAndProviderAndDisconnectedAtIsNull(agentId, CaseMeetingNote.FIREFLIES)
            .ifPresent(connection -> connection.disconnect(clock.instant()));
    }

    /** The agent's Fireflies key opened for one call. The seed provider needs none. */
    @Transactional(readOnly = true)
    public FirefliesAccess firefliesAccess(String agentId) {
        if (!transcripts.needsKey()) {
            TranscriptPort.Account demo = transcripts.account(null);
            return new FirefliesAccess(null, demo.email(), demo.name());
        }
        MeetingSourceConnection connection = connections.findByAgentIdAndProviderAndDisconnectedAtIsNull(agentId, CaseMeetingNote.FIREFLIES)
            .orElseThrow(() -> new MeetingSourceException.NotConnected("Connect your Fireflies key first"));
        return new FirefliesAccess(cipher.decrypt(connection.credentialEncrypted(), connection.keyId()),
            connection.accountEmail(), connection.accountName());
    }

    /** A Google access token that holds the Calendar permission. The seed provider needs none. */
    public Optional<String> calendarAccessToken(String agentId) {
        if (!calendar.needsGoogleAccess()) {
            return Optional.empty();
        }
        if (!mailbox.hasScope(agentId, CalendarPort.SCOPE)) {
            throw new MeetingSourceException.NotConnected("Reconnect Gmail to share your Google Calendar");
        }
        try {
            return Optional.of(mailbox.accessToken(agentId));
        } catch (MailboxException.Revoked | MailboxException.NotConnected e) {
            throw new MeetingSourceException.NotConnected("Your Google access has expired. Reconnect Gmail");
        } catch (MailboxException e) {
            throw new MeetingSourceException.Unavailable("Google could not be reached", e);
        }
    }

    private CalendarState calendarState(String agentId) {
        if (!calendar.needsGoogleAccess()) {
            return CalendarState.CONNECTED;
        }
        if (!mailbox.isConfigured()) {
            return CalendarState.NOT_CONFIGURED;
        }
        if (mailbox.hasScope(agentId, CalendarPort.SCOPE)) {
            return CalendarState.CONNECTED;
        }
        return mailbox.status(agentId).state() == MailboxConnectionService.State.NOT_CONNECTED
            ? CalendarState.NOT_CONNECTED : CalendarState.RECONNECT_FOR_CALENDAR;
    }

    private Fireflies firefliesStatus(String agentId) {
        if (!transcripts.needsKey()) {
            return new Fireflies(FirefliesState.CONNECTED, transcripts.account(null).email(), null);
        }
        if (!cipher.isConfigured()) {
            return new Fireflies(FirefliesState.NOT_CONFIGURED, null, null);
        }
        return connections.findByAgentIdAndProviderAndDisconnectedAtIsNull(agentId, CaseMeetingNote.FIREFLIES)
            .map(c -> new Fireflies(FirefliesState.CONNECTED, c.accountEmail(), c.connectedAt()))
            .orElseGet(() -> new Fireflies(FirefliesState.NOT_CONNECTED, null, null));
    }
}
