package com.scrooge.crm.clientmanagement.domain.client;

import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import java.util.UUID;

/**
 * Removes or replaces everything else this service holds about an erased client, inside the caller's
 * transaction: notes, reminders, onboarding documents and links are deleted; the client's audit events
 * and the emails sent to them stay, with their encrypted values replaced; queued emails are not sent.
 */
public interface ClientErasureStorePort {

    ErasedRecords eraseRecords(String legalEntityId, UUID clientId, EncryptedPayload auditPlaceholder,
        EncryptedPayload addressPlaceholder);

    /** Row counts, for the log; they never include values. */
    record ErasedRecords(int notes, int reminders, int documents, int links, int auditEvents,
        int emailRecipients, int unsentEmails) {
    }
}
