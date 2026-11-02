package com.scrooge.crm.clientrequest.domain.mailbox;

import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.ClientContact;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Finds new client emails in an agent's Gmail and queues each for {@link MailIntakeWorker}, which sorts it into a case.
 * Intake is automatic: every task syncs every connected agent every 5 minutes, and Fetch syncs the caller at once.
 * Neither waits for the model, so Fetch answers in about the time of one Gmail search.
 *
 * <p>Fetch runs as the agent, so it also copies their client contacts from Client Management and keeps their User
 * Management id; the 5-minute sync and the worker run without a token and use that copy. An agent who has not pressed
 * Fetch within {@code client-list-max-age-hours} is not synced, so a client moved to another agent stops matching.
 *
 * <p>A message is queued once ({@link MailIntakeStore#claim}), and the worker is safe to run twice on it, so a sync
 * racing Fetch, or two tasks, never make two cases. Only one task runs the 5-minute sync at a time (an advisory lock).
 */
@Service
public class MailIntakeService {

    private static final Logger log = LoggerFactory.getLogger(MailIntakeService.class);

    private final MailboxConnectionService connections;
    private final MailboxPreferenceService preferences;
    private final GmailPort gmail;
    private final ClientDirectoryPort directory;
    private final CaseService cases;
    private final MailIntakeStore store;
    private final MailIntakeQueuePort queue;
    private final TransactionTemplate syncTransaction;
    private final TransactionTemplate agentTransaction;
    private final int maxMessages;
    private final Duration clientListMaxAge;

    public MailIntakeService(MailboxConnectionService connections, MailboxPreferenceService preferences, GmailPort gmail,
                             ClientDirectoryPort directory, CaseService cases, MailIntakeStore store, MailIntakeQueuePort queue,
                             PlatformTransactionManager transactions,
                             @Value("${crm.client-request.gmail.max-messages-per-fetch:50}") int maxMessages,
                             @Value("${crm.client-request.gmail.client-list-max-age-hours:24}") int clientListMaxAgeHours) {
        this.connections = connections;
        this.preferences = preferences;
        this.gmail = gmail;
        this.directory = directory;
        this.cases = cases;
        this.store = store;
        this.queue = queue;
        this.syncTransaction = new TransactionTemplate(transactions);
        this.agentTransaction = new TransactionTemplate(transactions);
        this.agentTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.maxMessages = maxMessages;
        this.clientListMaxAge = Duration.ofHours(clientListMaxAgeHours);
    }

    /**
     * What a sync found. {@code queued} emails are being sorted now and appear as cases or replies within moments.
     * {@code skippedNotClient}, {@code skippedCalendar}, {@code createdCases} and {@code updatedCases} are known only once
     * sorted, so they are always 0 and empty; they stay for the previous release's frontend, which reads them.
     */
    public record FetchResult(
        String query,
        int scanned,
        int alreadyImported,
        int skippedNotClient,
        int skippedCalendar,
        int failed,
        List<String> createdCases,
        List<String> updatedCases,
        int queued,
        int alreadyQueued
    ) {
    }

    /** The agent pressed Fetch: refresh their client contacts, then sync. Returns without waiting for any email to be sorted. */
    public FetchResult fetch(String agentId) {
        connections.accessToken(agentId);
        List<ClientContact> clients = directory.myClients();
        store.refreshClients(agentId, cases.assigneeFor(agentId), clients);
        return sync(agentId);
    }

    /** The agent disconnected Gmail: their copy of client contacts is no longer needed. */
    public void disconnected(String agentId) {
        store.forgetClients(agentId);
    }

    /** One agent: search their Gmail with their saved settings and queue each email not yet imported or queued. */
    public FetchResult sync(String agentId) {
        String accessToken = connections.accessToken(agentId);
        Map<String, ClientContact> clientsByEmail = clientsByEmail(store.clients(agentId));
        String query = GmailQuery.build(preferences.forAgent(agentId), clientsByEmail.keySet());
        if (clientsByEmail.isEmpty()) {
            // With no clients nothing can become a case, and the search would be the whole inbox.
            connections.recordFetch(agentId);
            return new FetchResult(query, 0, 0, 0, 0, 0, List.of(), List.of(), 0, 0);
        }
        int alreadyImported = 0;
        int queued = 0;
        int alreadyQueued = 0;
        int failed = 0;
        List<String> ids = gmail.searchMessageIds(accessToken, query, maxMessages);
        for (String id : ids) {
            if (cases.isImported(id)) {
                alreadyImported++;
            } else if (!store.claim(agentId, id)) {
                alreadyQueued++;
            } else {
                try {
                    queue.send(agentId, id);
                    queued++;
                } catch (RuntimeException e) {
                    // Claimed but not sent: a later sync queues it again once REQUEUE_AFTER has passed.
                    failed++;
                    log.warn("gmail message could not be queued for intake: {}", e.getClass().getSimpleName());
                }
            }
        }
        connections.recordFetch(agentId);
        return new FetchResult(query, ids.size(), alreadyImported, 0, 0, failed, List.of(), List.of(), queued, alreadyQueued);
    }

    /**
     * The 5-minute sync, on every task: the first to take the lock syncs every agent, the others return at once (-1).
     * Each agent syncs in its own transaction, so one whose Gmail fails or needs reconnecting does not stop the rest.
     * Returns the number of emails queued.
     */
    public int syncAll() {
        Integer queued = syncTransaction.execute(status -> {
            if (!store.trySyncLock()) {
                return -1;
            }
            int total = 0;
            for (String agentId : store.agentsToSync(clientListMaxAge)) {
                try {
                    FetchResult result = agentTransaction.execute(inner -> {
                        try {
                            return sync(agentId);
                        } catch (MailboxException.Revoked e) {
                            // Caught inside, so the transaction commits the "needs reconnecting" mark and later syncs skip them.
                            return null;
                        }
                    });
                    total += result == null ? 0 : result.queued();
                } catch (RuntimeException e) {
                    log.warn("gmail sync failed for one agent: {}", e.getClass().getSimpleName());
                }
            }
            return total;
        });
        return queued == null ? -1 : queued;
    }

    /**
     * Index by email. An address shared by two clients is left out: a case cannot say which of them wrote.
     */
    public static Map<String, ClientContact> clientsByEmail(List<ClientContact> clients) {
        Map<String, ClientContact> byEmail = new HashMap<>();
        Map<String, Boolean> ambiguous = new HashMap<>();
        for (ClientContact client : clients) {
            if (client.email() == null || client.email().isBlank()) {
                continue;
            }
            String email = client.email().strip().toLowerCase(Locale.ROOT);
            if (byEmail.putIfAbsent(email, client) != null) {
                ambiguous.put(email, true);
            }
        }
        ambiguous.keySet().forEach(byEmail::remove);
        return byEmail;
    }
}
