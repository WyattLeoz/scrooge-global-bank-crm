package com.scrooge.crm.clientrequest.domain.mailbox;

import com.scrooge.crm.clientrequest.domain.ClientContact;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** What background Gmail intake keeps in the database: the agent's client contacts, and each message it queued. */
@Service
public class MailIntakeStore {

    /** Advisory-lock key space for intake ("MAIL"); the 5-minute sync is key 1 in it. */
    static final int LOCK_SPACE = 0x4d41494c;
    static final int SYNC_LOCK = 1;
    /** A message not finished this long after it was queued is queued again: its delivery or its worker was lost. */
    static final Duration REQUEUE_AFTER = Duration.ofMinutes(30);
    /** Queued at most this many times by syncs; SQS's own retries and dead-letter queue sit underneath. */
    static final int MAX_ENQUEUES = 3;

    private final Clock clock;
    private final MailboxConnectionRepository connections;
    private final MailboxClientContactRepository contacts;
    private final MailIntakeItemRepository items;

    public MailIntakeStore(Clock clock, MailboxConnectionRepository connections, MailboxClientContactRepository contacts,
                           MailIntakeItemRepository items) {
        this.clock = clock;
        this.connections = connections;
        this.contacts = contacts;
        this.items = items;
    }

    /** Replaces the agent's copy of their client contacts, and keeps their User Management id for the cases intake opens. */
    @Transactional
    public void refreshClients(String agentId, UUID userId, List<ClientContact> clients) {
        MailboxConnection connection = connections.findByAgentIdAndDisconnectedAtIsNull(agentId)
            .orElseThrow(MailboxException.NotConnected::new);
        contacts.deleteByAgent(agentId);
        contacts.saveAll(clients.stream().filter(c -> c.email() != null && !c.email().isBlank())
            .map(c -> new MailboxClientContact(agentId, c)).toList());
        connection.clientsRefreshed(userId, clock.instant());
        connections.save(connection);
    }

    /** Disconnecting Gmail drops the copy; the next Fetch after reconnecting makes a new one. */
    @Transactional
    public void forgetClients(String agentId) {
        contacts.deleteByAgent(agentId);
    }

    @Transactional(readOnly = true)
    public List<ClientContact> clients(String agentId) {
        return contacts.findByAgentId(agentId).stream().map(MailboxClientContact::contact).toList();
    }

    /** The agent's User Management id, while their Gmail is connected and Fetch has recorded it. */
    @Transactional(readOnly = true)
    public Optional<UUID> userId(String agentId) {
        return connections.findByAgentIdAndDisconnectedAtIsNull(agentId).map(MailboxConnection::userId);
    }

    /** Agents connected and not waiting to reconnect, whose contacts Fetch copied within {@code maxAge}. */
    @Transactional(readOnly = true)
    public List<String> agentsToSync(Duration maxAge) {
        return connections.findByDisconnectedAtIsNullAndStatusAndUserIdIsNotNullAndClientsRefreshedAtAfter(
            MailboxConnection.CONNECTED, clock.instant().minus(maxAge)).stream().map(MailboxConnection::agentId).toList();
    }

    /** True when this caller should send the message; committed before it is sent, so the worker always finds it. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean claim(String agentId, String gmailMessageId) {
        Instant now = clock.instant();
        return items.claim(gmailMessageId, agentId, now, now.minus(REQUEUE_AFTER), MAX_ENQUEUES) == 1;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void finish(String gmailMessageId, String outcome) {
        items.finish(gmailMessageId, outcome, clock.instant());
    }

    /** Must run inside the sync's transaction; the lock is held until it ends. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean trySyncLock() {
        return items.tryTransactionLock(LOCK_SPACE, SYNC_LOCK);
    }
}
