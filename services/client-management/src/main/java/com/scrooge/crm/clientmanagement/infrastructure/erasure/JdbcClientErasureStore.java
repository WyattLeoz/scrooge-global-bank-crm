package com.scrooge.crm.clientmanagement.infrastructure.erasure;

import com.scrooge.crm.clientmanagement.domain.client.ClientErasureStorePort;
import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The SQL side of an erasure. {@code crm.client_erasure} is set for this transaction only (V38's
 * triggers then allow the encrypted columns of audit_event and email_recipient to be replaced, and
 * nothing else); it ends with the transaction.
 */
@Repository
class JdbcClientErasureStore implements ClientErasureStorePort {

    private final JdbcTemplate jdbc;

    JdbcClientErasureStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public ErasedRecords eraseRecords(String legalEntityId, UUID clientId, EncryptedPayload auditPlaceholder,
        EncryptedPayload addressPlaceholder) {
        jdbc.queryForObject("SELECT set_config('crm.client_erasure', 'on', true)", String.class);

        int reminders = jdbc.update(
            "DELETE FROM client_reminder_state WHERE legal_entity_id = ? AND client_id = ?", legalEntityId, clientId);
        int notes = jdbc.update(
            "DELETE FROM client_note WHERE legal_entity_id = ? AND client_id = ?", legalEntityId, clientId);
        // The client row is in this legal entity (the caller checked), and documents and links have no
        // legal entity column of their own.
        int documents = jdbc.update("DELETE FROM client_document WHERE client_id = ?", clientId);
        int links = jdbc.update("DELETE FROM client_verification_token WHERE client_id = ?", clientId);

        int auditEvents = jdbc.update("""
            UPDATE audit_event SET encryption_key_id = ?, encrypted_change_data = ?
            WHERE legal_entity_id = ? AND client_id = ?
            """, auditPlaceholder.keyId(), auditPlaceholder.ciphertext(), legalEntityId, clientId);
        // The fingerprint is a hash of the address, so it goes too; a hash of the row's own ID keeps it
        // unique per email.
        int recipients = jdbc.update("""
            UPDATE email_recipient r
            SET address_fingerprint = encode(sha256(convert_to('erased:' || r.recipient_id::text, 'UTF8')), 'hex'),
                encryption_key_id = ?, encrypted_address = ?
            FROM email_event e
            WHERE r.email_event_id = e.event_id AND e.legal_entity_id = ? AND e.client_id = ?
            """, addressPlaceholder.keyId(), addressPlaceholder.ciphertext(), legalEntityId, clientId);
        int unsent = jdbc.update("""
            UPDATE email_outbox o SET delivery_state = 'FAILED'
            FROM email_event e
            WHERE o.event_id = e.event_id AND e.legal_entity_id = ? AND e.client_id = ?
              AND o.delivery_state IN ('PENDING', 'IN_PROGRESS')
            """, legalEntityId, clientId);
        unsent += jdbc.update("""
            UPDATE account_notification_outbox SET delivery_state = 'FAILED'
            WHERE client_id = ? AND delivery_state IN ('PENDING', 'IN_PROGRESS')
            """, clientId);
        return new ErasedRecords(notes, reminders, documents, links, auditEvents, recipients, unsent);
    }
}
