package com.scrooge.crm.clientrequest.domain.mailbox;

import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.Classification;
import com.scrooge.crm.clientrequest.domain.ClientContact;
import com.scrooge.crm.clientrequest.domain.MailMessage;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import com.scrooge.crm.clientrequest.domain.classification.RequestClassifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * Reads an agent's Gmail and turns client emails into cases.
 *
 * <p>Per message: already imported, skip. In the thread of an open case and from that case's client,
 * add it to the case. From a registered client of this agent, open a classified case. Anything else
 * is left alone. Each message is saved in its own transaction, so one bad message never loses the
 * rest, and a repeated or overlapping fetch never duplicates a case (the Gmail id is unique).
 *
 * <p>Not transactional itself: the Gmail and model calls happen outside any database transaction.
 */
@Service
public class MailIntakeService {

    private static final Logger log = LoggerFactory.getLogger(MailIntakeService.class);

    private final MailboxConnectionService connections;
    private final MailboxPreferenceService preferences;
    private final GmailPort gmail;
    private final ClientDirectoryPort directory;
    private final RequestClassifier classifier;
    private final CaseService cases;
    private final com.scrooge.crm.clientrequest.domain.documents.DocumentReadingService documents;
    private final int maxMessages;

    public MailIntakeService(MailboxConnectionService connections, MailboxPreferenceService preferences, GmailPort gmail,
                             ClientDirectoryPort directory, RequestClassifier classifier, CaseService cases,
                             com.scrooge.crm.clientrequest.domain.documents.DocumentReadingService documents,
                             @Value("${crm.client-request.gmail.max-messages-per-fetch:50}") int maxMessages) {
        this.connections = connections;
        this.preferences = preferences;
        this.gmail = gmail;
        this.directory = directory;
        this.classifier = classifier;
        this.cases = cases;
        this.documents = documents;
        this.maxMessages = maxMessages;
    }

    public record FetchResult(
        String query,
        int scanned,
        int alreadyImported,
        int skippedNotClient,
        int skippedCalendar,
        int failed,
        List<String> createdCases,
        List<String> updatedCases
    ) {
    }

    public FetchResult fetch(String agentId) {
        String accessToken = connections.accessToken(agentId);
        Map<String, ClientContact> clientsByEmail = clientsByEmail(directory.myClients());
        String query = GmailQuery.build(preferences.forAgent(agentId), clientsByEmail.keySet());

        int alreadyImported = 0;
        int skippedNotClient = 0;
        int skippedCalendar = 0;
        int failed = 0;
        List<String> created = new ArrayList<>();
        List<String> updated = new ArrayList<>();
        List<String> ids = gmail.searchMessageIds(accessToken, query, maxMessages);
        for (String id : ids) {
            if (cases.isImported(id)) {
                alreadyImported++;
                continue;
            }
            try {
                MailMessage mail = gmail.message(accessToken, id);
                // Before the thread match: an "Accepted:" reply in a case's thread is not something the client wrote.
                if (isCalendarInvitation(mail)) {
                    skippedCalendar++;
                    continue;
                }
                Optional<RequestCase> openCase = cases.openCaseInThread(agentId, mail.threadId());
                if (openCase.isPresent() && mail.fromAddress().equalsIgnoreCase(openCase.get().clientEmail())) {
                    cases.recordClientReply(openCase.get().id(), mail);
                    updated.add(openCase.get().caseNumber());
                    // Documents often come in a reply; the change they support is read from the case's first email.
                    readAttachments(mail, accessToken);
                    continue;
                }
                ClientContact client = clientsByEmail.get(mail.fromAddress());
                if (client == null) {
                    skippedNotClient++;
                    continue;
                }
                Classification classification = classifier.classify(mail.subject(), mail.bodyText());
                created.add(cases.openFromEmail(mail, client, classification, agentId));
                readAttachments(mail, accessToken);
            } catch (DataIntegrityViolationException e) {
                // Another fetch imported it between the check and the insert.
                alreadyImported++;
            } catch (MailboxException e) {
                throw e;
            } catch (RuntimeException e) {
                failed++;
                log.warn("gmail message could not be imported: {}", e.getClass().getSimpleName());
            }
        }
        connections.recordFetch(agentId);
        return new FetchResult(query, ids.size(), alreadyImported, skippedNotClient, skippedCalendar, failed, created, updated);
    }

    /** Subjects Google Calendar puts on invitation emails and on the replies to them. */
    private static final Pattern CALENDAR_SUBJECT = Pattern.compile(
        "^(invitation|updated invitation|accepted|declined|tentatively accepted|canceled event|cancelled event)( with note)?:",
        Pattern.CASE_INSENSITIVE);

    /** An invitation carries an iCalendar part; the subject catches the ones whose part Gmail did not expose. */
    static boolean isCalendarInvitation(MailMessage mail) {
        return mail.hasCalendarPart() || CALENDAR_SUBJECT.matcher(mail.subject() == null ? "" : mail.subject().strip()).find();
    }

    /** Best effort: a file that cannot be read never fails the fetch. */
    private void readAttachments(MailMessage mail, String accessToken) {
        if (mail.attachments().isEmpty() || !documents.isEnabled()) {
            return;
        }
        for (var attachment : cases.attachmentsOf(mail.id())) {
            try {
                documents.read(attachment, () -> accessToken);
            } catch (MailboxException e) {
                throw e;
            } catch (RuntimeException e) {
                log.warn("attachment could not be read during intake: {}", e.getClass().getSimpleName());
            }
        }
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
