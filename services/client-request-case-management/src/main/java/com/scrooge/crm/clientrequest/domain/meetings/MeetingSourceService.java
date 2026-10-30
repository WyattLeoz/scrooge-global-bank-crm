package com.scrooge.crm.clientrequest.domain.meetings;

import com.scrooge.crm.clientrequest.domain.mailbox.CredentialCipherPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxAuthorizationPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxConnectionService;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxException;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Where an agent's meetings come from: their own Google Calendar connection and their own Fireflies API
 * key, both sealed with the same cipher as Gmail tokens. Neither is shared between agents.
 */
@Service
public class MeetingSourceService {

    private final Clock clock;
    private final CredentialCipherPort cipher;
    private final MailboxConnectionService mailbox;
    private final MailboxAuthorizationPort authorization;
    private final MeetingSourceConnectionRepository connections;
    private final TranscriptPort transcripts;
    private final CalendarPort calendar;

    public MeetingSourceService(Clock clock, CredentialCipherPort cipher, MailboxConnectionService mailbox,
                                MailboxAuthorizationPort authorization, MeetingSourceConnectionRepository connections,
                                TranscriptPort transcripts, CalendarPort calendar) {
        this.clock = clock;
        this.cipher = cipher;
        this.mailbox = mailbox;
        this.authorization = authorization;
        this.connections = connections;
        this.transcripts = transcripts;
        this.calendar = calendar;
    }

    public enum CalendarState { NOT_CONFIGURED, NOT_CONNECTED, RECONNECT, CONNECTED }

    public enum FirefliesState { NOT_CONFIGURED, NOT_CONNECTED, CONNECTED }

    /** {@code viaGmail} is true for an older Gmail connection that already holds the Calendar permission. */
    public record Calendar(CalendarState state, String accountEmail, Instant connectedAt, Instant lastUsedAt, boolean viaGmail) {
    }

    public record Fireflies(FirefliesState state, String accountEmail, Instant connectedAt, Instant lastUsedAt) {
    }

    /** {@code builtIn} is true when bundled example meetings stand in for Google Calendar and Fireflies. */
    public record Sources(Calendar calendar, Fireflies fireflies, boolean builtIn) {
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
        return new Sources(calendarStatus(agentId), firefliesStatus(agentId), !transcripts.needsKey());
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
        return new Fireflies(FirefliesState.CONNECTED, account.email(), now, null);
    }

    @Transactional
    public void disconnectFireflies(String agentId) {
        connections.findByAgentIdAndProviderAndDisconnectedAtIsNull(agentId, CaseMeetingNote.FIREFLIES)
            .ifPresent(connection -> connection.disconnect(clock.instant()));
    }

    /** The agent's Fireflies key opened for one call. The seed provider needs none. */
    @Transactional
    public FirefliesAccess firefliesAccess(String agentId) {
        if (!transcripts.needsKey()) {
            TranscriptPort.Account demo = transcripts.account(null);
            return new FirefliesAccess(null, demo.email(), demo.name());
        }
        MeetingSourceConnection connection = connections.findByAgentIdAndProviderAndDisconnectedAtIsNull(agentId, CaseMeetingNote.FIREFLIES)
            .orElseThrow(() -> new MeetingSourceException.NotConnected("Connect your Fireflies key first"));
        connection.recordUse(clock.instant());
        return new FirefliesAccess(cipher.decrypt(connection.credentialEncrypted(), connection.keyId()),
            connection.accountEmail(), connection.accountName());
    }

    /** Starts connecting the agent's Google Calendar, on its own consent and not through Gmail. */
    @Transactional
    public MailboxConnectionService.Handshake beginCalendar(String agentId) {
        return mailbox.begin(agentId, MailboxAuthorizationPort.Purpose.CALENDAR);
    }

    /** Finishes the Calendar handshake from Google's redirect. Never throws for a bad callback; returns false. */
    @Transactional
    public boolean completeCalendar(String state, String bindingToken, String code) {
        return mailbox.spend(state, bindingToken, code, MailboxAuthorizationPort.Purpose.CALENDAR).map(spent -> {
            CredentialCipherPort.Encrypted sealed = cipher.encrypt(spent.grant().refreshToken());
            String email = spent.grant().emailAddress();
            Instant now = clock.instant();
            connections.findByAgentIdAndProviderAndDisconnectedAtIsNull(spent.agentId(), MeetingSourceConnection.GOOGLE_CALENDAR)
                .ifPresentOrElse(existing -> existing.replace(sealed, email, null, now),
                    () -> connections.save(MeetingSourceConnection.connect(spent.agentId(), MeetingSourceConnection.GOOGLE_CALENDAR,
                        sealed, email, null, now)));
            return true;
        }).orElse(false);
    }

    public URI calendarLandingUrl(boolean connected) {
        return mailbox.landingUrl(connected, MailboxAuthorizationPort.Purpose.CALENDAR);
    }

    /**
     * Forgets the Calendar connection. Google is not asked to revoke it: a revoke ends the whole grant for this
     * app and account, which would also cut off Gmail when the agent uses one account for both.
     */
    @Transactional
    public void disconnectCalendar(String agentId) {
        connections.findByAgentIdAndProviderAndDisconnectedAtIsNull(agentId, MeetingSourceConnection.GOOGLE_CALENDAR)
            .ifPresent(connection -> connection.disconnect(clock.instant()));
    }

    /**
     * A Google access token that holds the Calendar permission. The seed provider needs none. The agent's own
     * Calendar connection comes first; a Gmail connection made before Calendar had its own consent is still
     * used if it holds the permission.
     */
    @Transactional(noRollbackFor = MeetingSourceException.NotConnected.class)
    public Optional<String> calendarAccessToken(String agentId) {
        if (!calendar.needsGoogleAccess()) {
            return Optional.empty();
        }
        Optional<MeetingSourceConnection> own = connections
            .findByAgentIdAndProviderAndDisconnectedAtIsNull(agentId, MeetingSourceConnection.GOOGLE_CALENDAR);
        if (own.isPresent()) {
            return Optional.of(refreshCalendar(own.get()));
        }
        if (!mailbox.hasScope(agentId, CalendarPort.SCOPE)) {
            throw new MeetingSourceException.NotConnected("Connect Google Calendar to share your meetings");
        }
        try {
            return Optional.of(mailbox.accessToken(agentId));
        } catch (MailboxException.Revoked | MailboxException.NotConnected e) {
            throw new MeetingSourceException.NotConnected("Your Google access has expired. Connect Google Calendar again");
        } catch (MailboxException e) {
            throw new MeetingSourceException.Unavailable("Google could not be reached", e);
        }
    }

    // ponytail: one refresh per lookup, no cache. Add one like MailboxConnectionService's if lookups get frequent.
    private String refreshCalendar(MeetingSourceConnection connection) {
        if (connection.needsReauth()) {
            throw new MeetingSourceException.NotConnected("Your Google Calendar access has expired. Reconnect Google Calendar");
        }
        try {
            MailboxAuthorizationPort.Access access =
                authorization.refresh(cipher.decrypt(connection.credentialEncrypted(), connection.keyId()));
            if (access.rotatedRefreshToken() != null) {
                connection.rotate(cipher.encrypt(access.rotatedRefreshToken()));
            }
            connection.recordUse(clock.instant());
            return access.accessToken();
        } catch (MailboxException.Revoked e) {
            // Kept even though this lookup fails (see noRollbackFor), so the agent is asked to reconnect.
            connection.markNeedsReauth();
            throw new MeetingSourceException.NotConnected("Your Google Calendar access has expired. Reconnect Google Calendar");
        } catch (MailboxException e) {
            throw new MeetingSourceException.Unavailable("Google could not be reached", e);
        }
    }

    private Calendar calendarStatus(String agentId) {
        if (!calendar.needsGoogleAccess()) {
            return new Calendar(CalendarState.CONNECTED, null, null, null, false);
        }
        if (!mailbox.isConfigured()) {
            return new Calendar(CalendarState.NOT_CONFIGURED, null, null, null, false);
        }
        Optional<MeetingSourceConnection> own = connections
            .findByAgentIdAndProviderAndDisconnectedAtIsNull(agentId, MeetingSourceConnection.GOOGLE_CALENDAR);
        if (own.isPresent()) {
            MeetingSourceConnection c = own.get();
            return new Calendar(c.needsReauth() ? CalendarState.RECONNECT : CalendarState.CONNECTED,
                c.accountEmail(), c.connectedAt(), c.lastUsedAt(), false);
        }
        if (mailbox.hasScope(agentId, CalendarPort.SCOPE)) {
            MailboxConnectionService.Status gmail = mailbox.status(agentId);
            return new Calendar(CalendarState.CONNECTED, gmail.emailAddress(), gmail.connectedAt(), null, true);
        }
        return new Calendar(CalendarState.NOT_CONNECTED, null, null, null, false);
    }

    private Fireflies firefliesStatus(String agentId) {
        if (!transcripts.needsKey()) {
            return new Fireflies(FirefliesState.CONNECTED, transcripts.account(null).email(), null, null);
        }
        if (!cipher.isConfigured()) {
            return new Fireflies(FirefliesState.NOT_CONFIGURED, null, null, null);
        }
        return connections.findByAgentIdAndProviderAndDisconnectedAtIsNull(agentId, CaseMeetingNote.FIREFLIES)
            .map(c -> new Fireflies(FirefliesState.CONNECTED, c.accountEmail(), c.connectedAt(), c.lastUsedAt()))
            .orElseGet(() -> new Fireflies(FirefliesState.NOT_CONNECTED, null, null, null));
    }
}
