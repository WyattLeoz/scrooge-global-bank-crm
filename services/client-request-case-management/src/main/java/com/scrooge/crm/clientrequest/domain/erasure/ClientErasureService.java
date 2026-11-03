package com.scrooge.crm.clientrequest.domain.erasure;

import com.scrooge.crm.clientrequest.domain.AuditOutbox;
import com.scrooge.crm.clientrequest.domain.AuditOutboxRepository;
import com.scrooge.crm.clientrequest.domain.documents.DocumentPipelinePort;
import com.scrooge.crm.clientrequest.domain.documents.DocumentReadingService;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerService;
import java.time.Clock;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * This service's half of erasing a client (GDPR right to erasure), after Client Management erased them. Their cases stay
 * as tombstones with ids, statuses and times, so counts and the audit trail still resolve; every copy of their personal
 * data here is blanked, their contact copies deleted, their notetaker transcripts deleted and their stored files deleted.
 *
 * <p>Safe to run any number of times for the same client, and in any state a stopped run left: the database part is one
 * transaction that changes only rows not yet blank, and the files are deleted after it commits, by the keys the rows
 * keep. A run that dies after the commit is finished by the next delivery, which finds the same keys; deleting a file
 * already gone succeeds. Throws when it should be tried again, so the event is delivered again and in the end
 * dead-lettered, which raises an alarm.
 */
@Service
public class ClientErasureService {

    private static final Logger log = LoggerFactory.getLogger(ClientErasureService.class);

    private final ClientErasureStore store;
    private final DocumentPipelinePort documents;
    private final NotetakerService notetakers;
    private final AuditOutboxRepository audits;
    private final TransactionOperations transactions;
    private final Clock clock;

    public ClientErasureService(ClientErasureStore store, DocumentPipelinePort documents, NotetakerService notetakers,
                                AuditOutboxRepository audits, TransactionOperations transactions, Clock clock) {
        this.store = store;
        this.documents = documents;
        this.notetakers = notetakers;
        this.audits = audits;
        this.transactions = transactions;
        this.clock = clock;
    }

    /**
     * @param cases the client's cases, kept as tombstones
     * @param changedRows rows blanked or deleted by this run; 0 when the client was already erased
     * @param filesDeleted stored files whose deletion was asked for (again, on a repeat run)
     * @param transcriptsDeleted notetaker transcripts deleted now; any left are deleted by the notetaker sweep
     */
    public record Result(int cases, int changedRows, int filesDeleted, int transcriptsDeleted) {
    }

    public Result erase(ClientErasureRequest request) {
        String clientId = request.clientId().toString();
        // Before the database: the bots' live status is still on their rows, so one in a call can be taken out.
        int transcripts = forgetTranscripts(clientId);
        Instant now = clock.instant();
        ClientErasureStore.Erased erased = transactions.execute(status -> {
            ClientErasureStore.Erased result = store.erase(clientId, now);
            if (!audits.existsByIdempotencyKey(AuditOutbox.clientDataErasedKey(clientId))) {
                audits.save(AuditOutbox.clientDataErased(clientId, now));
            }
            return result;
        });
        int files = deleteFiles(clientId, erased);
        return new Result(erased.cases(), erased.changedRows(), files, transcripts);
    }

    /** Best effort: a transcript the notetaker can't delete now is deleted by its sweep, as the row is marked stopped. */
    private int forgetTranscripts(String clientId) {
        try {
            return notetakers.forgetClient(clientId);
        } catch (RuntimeException e) {
            log.warn("notetaker transcripts of erased client {} are left to the sweep: {}", clientId, e.getClass().getSimpleName());
            return 0;
        }
    }

    private int deleteFiles(String clientId, ClientErasureStore.Erased erased) {
        if (erased.storedKeys().isEmpty()) {
            return 0;
        }
        if (!documents.isEnabled()) {
            // Files were stored when the bucket was configured; failing keeps the event for the dead-letter queue and alarm.
            throw new IllegalStateException("erased client's stored files cannot be deleted: the documents bucket is not configured");
        }
        int deleted = 0;
        for (String key : erased.storedKeys()) {
            if (!key.startsWith(DocumentReadingService.KEY_PREFIX)) {
                log.warn("an attachment of erased client {} is stored outside {}, which this service does not delete", clientId,
                    DocumentReadingService.KEY_PREFIX);
                continue;
            }
            documents.delete(key);
            deleted++;
        }
        return deleted;
    }
}
