package com.scrooge.crm.clientrequest.domain;

import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Audits Case Desk actions that have no entry on a case's timeline: an agent's own priority rules and Google
 * connections, AI drafts, document reads and downloads. Each goes to the audit outbox in the caller's transaction, so
 * the action and its record are kept or lost together. Only identifiers and codes are recorded: never an email, a
 * document, a prompt or what a model wrote.
 */
@Service
public class AuditTrail {

    public static final String PRIORITY_RULES_SAVED = "CASE_PRIORITY_RULES_SAVED";
    public static final String PRIORITY_RULES_RESET = "CASE_PRIORITY_RULES_RESET";
    public static final String PRIORITY_RULES_DRAFTED_BY_AI = "CASE_PRIORITY_RULES_DRAFTED_BY_AI";
    public static final String REPLY_DRAFTED = "CASE_REPLY_DRAFTED";
    public static final String MAILBOX_CONNECTED = "CASE_MAILBOX_CONNECTED";
    public static final String MAILBOX_DISCONNECTED = "CASE_MAILBOX_DISCONNECTED";
    public static final String CALENDAR_CONNECTED = "CASE_CALENDAR_CONNECTED";
    public static final String CALENDAR_DISCONNECTED = "CASE_CALENDAR_DISCONNECTED";
    public static final String DOCUMENT_READ_REQUESTED = "CASE_DOCUMENT_READ_REQUESTED";
    public static final String DOCUMENT_CHECKED = "CASE_DOCUMENT_CHECKED";
    public static final String ATTACHMENT_DOWNLOADED = "CASE_ATTACHMENT_DOWNLOADED";

    /** A case the agent opened from an AI proposal (Client Memory's notes or a transcript). */
    public static final String AI_PROPOSED = "AI_PROPOSED";
    /** A reply draft or rule draft a model wrote. */
    public static final String AI_MODEL = "AI_MODEL";
    /** A reply draft from the standard template, because the model was off, failed or was overruled by the checks. */
    public static final String STANDARD_REPLY = "STANDARD_REPLY";

    private final AuditOutboxRepository outbox;
    private final RequestCaseRepository cases;
    private final Clock clock;

    public AuditTrail(AuditOutboxRepository outbox, RequestCaseRepository cases, Clock clock) {
        this.outbox = outbox;
        this.cases = cases;
        this.clock = clock;
    }

    /** An action of the agent's own, about no case or client: their rules or their Google connections. */
    @Transactional
    public void agentAction(String action, String actorId) {
        outbox.save(AuditOutbox.action(action, null, null, actorId, clock.instant(), null, null));
    }

    /** An action of the agent's own, with where it came from, such as rules drafted by a model. */
    @Transactional
    public void agentAction(String action, String actorId, String origin) {
        outbox.save(AuditOutbox.action(action, null, null, actorId, clock.instant(), origin, null));
    }

    /** An action on a case, recorded with the case's client. */
    @Transactional
    public void caseAction(String action, RequestCase requestCase, String actorId, String origin, String reasonCode) {
        outbox.save(AuditOutbox.action(action, requestCase.id(), requestCase.clientRef(), actorId, clock.instant(), origin,
            reasonCode));
    }

    /** An action on a case known only by its id, such as a file on it; the client is looked up. */
    @Transactional
    public void caseAction(String action, UUID caseId, String actorId, String origin, String reasonCode) {
        String clientId = cases.findById(caseId).map(RequestCase::clientRef).orElse(null);
        outbox.save(AuditOutbox.action(action, caseId, clientId, actorId, clock.instant(), origin, reasonCode));
    }

    /**
     * A reason code from a code of our own, such as a draft's fallback ({@code model-off}): upper case, letters, digits
     * and underscores only, as the audit pipeline accepts. Null stays null.
     */
    public static String code(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String code = value.strip().toUpperCase(java.util.Locale.ROOT).replaceAll("[^A-Z0-9]+", "_").replaceAll("^_+|_+$", "");
        return code.length() < 2 || !Character.isLetter(code.charAt(0)) ? null : code.substring(0, Math.min(code.length(), 80));
    }
}
