package com.scrooge.crm.clientrequest.domain.mailbox;

import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.Classification;
import com.scrooge.crm.clientrequest.domain.ClientContact;
import com.scrooge.crm.clientrequest.domain.MailMessage;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import com.scrooge.crm.clientrequest.domain.classification.RequestClassifier;
import com.scrooge.crm.clientrequest.domain.documents.DocumentReadingService;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * Sorts one Gmail message from the case-intake queue: already imported, nothing to do. In the thread of an open case
 * and from that case's client, add it to the case. From one of the agent's clients, classify it (the model call) and
 * open a case. Anything else is left alone. Safe to run twice on the same message: the Gmail id is unique on cases.
 *
 * <p>Returns how it ended. Throws when it should be tried again (Gmail or the model failed), so the queue delivers the
 * message again and, after five tries, dead-letters it. A disconnected or revoked mailbox is not tried again: nothing
 * would change until the agent reconnects, and their next sync queues the message anew.
 */
@Service
public class MailIntakeWorker {

    private static final Logger log = LoggerFactory.getLogger(MailIntakeWorker.class);

    public enum Outcome { CREATED, UPDATED, ALREADY_IMPORTED, NOT_CLIENT, CALENDAR, NOT_CONNECTED }

    private final MailboxConnectionService connections;
    private final MailIntakeStore store;
    private final GmailPort gmail;
    private final RequestClassifier classifier;
    private final CaseService cases;
    private final DocumentReadingService documents;

    public MailIntakeWorker(MailboxConnectionService connections, MailIntakeStore store, GmailPort gmail, RequestClassifier classifier,
                            CaseService cases, DocumentReadingService documents) {
        this.connections = connections;
        this.store = store;
        this.gmail = gmail;
        this.classifier = classifier;
        this.cases = cases;
        this.documents = documents;
    }

    public Outcome process(String agentId, String gmailMessageId) {
        Outcome outcome;
        try {
            outcome = sort(agentId, gmailMessageId);
        } catch (DataIntegrityViolationException e) {
            // Another delivery of the same message opened its case between the check and the insert.
            outcome = Outcome.ALREADY_IMPORTED;
        } catch (MailboxException.NotConnected | MailboxException.Revoked e) {
            log.info("gmail intake skipped a message: the mailbox is disconnected or needs reconnecting");
            return Outcome.NOT_CONNECTED;
        }
        store.finish(gmailMessageId, outcome.name());
        return outcome;
    }

    private Outcome sort(String agentId, String id) {
        if (cases.isImported(id)) {
            return Outcome.ALREADY_IMPORTED;
        }
        UUID assignee = store.userId(agentId).orElseThrow(MailboxException.NotConnected::new);
        String accessToken = connections.accessToken(agentId);
        MailMessage mail = gmail.message(accessToken, id);
        // Before the thread match: an "Accepted:" reply in a case's thread is not something the client wrote.
        if (isCalendarInvitation(mail)) {
            return Outcome.CALENDAR;
        }
        Optional<RequestCase> openCase = cases.openCaseInThread(assignee, mail.threadId());
        if (openCase.isPresent() && mail.fromAddress().equalsIgnoreCase(openCase.get().clientEmail())) {
            cases.recordClientReply(openCase.get().id(), mail);
            // Documents often come in a reply; the change they support is read from the case's first email.
            readAttachments(mail, accessToken);
            return Outcome.UPDATED;
        }
        ClientContact client = MailIntakeService.clientsByEmail(store.clients(agentId)).get(mail.fromAddress());
        if (client == null) {
            return Outcome.NOT_CLIENT;
        }
        Classification classification = classifier.classify(mail.subject(), mail.bodyText());
        cases.openFromEmail(mail, client, classification, agentId, assignee);
        readAttachments(mail, accessToken);
        return Outcome.CREATED;
    }

    /** Subjects Google Calendar puts on invitation emails and on the replies to them. */
    private static final Pattern CALENDAR_SUBJECT = Pattern.compile(
        "^(invitation|updated invitation|accepted|declined|tentatively accepted|canceled event|cancelled event)( with note)?:",
        Pattern.CASE_INSENSITIVE);

    /** An invitation carries an iCalendar part; the subject catches the ones whose part Gmail did not expose. */
    static boolean isCalendarInvitation(MailMessage mail) {
        return mail.hasCalendarPart() || CALENDAR_SUBJECT.matcher(mail.subject() == null ? "" : mail.subject().strip()).find();
    }

    /** Best effort: a file that cannot be read never fails the message; its case is open and the agent can read it again. */
    private void readAttachments(MailMessage mail, String accessToken) {
        if (mail.attachments().isEmpty() || !documents.isEnabled()) {
            return;
        }
        for (var attachment : cases.attachmentsOf(mail.id())) {
            try {
                documents.read(attachment, () -> accessToken);
            } catch (RuntimeException e) {
                log.warn("attachment could not be read during intake: {}", e.getClass().getSimpleName());
            }
        }
    }
}
