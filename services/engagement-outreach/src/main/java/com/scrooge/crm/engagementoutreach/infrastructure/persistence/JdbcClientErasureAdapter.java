package com.scrooge.crm.engagementoutreach.infrastructure.persistence;

import com.scrooge.crm.engagementoutreach.domain.erasure.ClientErasurePort;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The free text Outreach holds about a client, removed in place. Every statement only touches rows
 * that still hold something to remove, so a second run updates nothing.
 *
 * <ul>
 *   <li>{@code contact_attempt.notes} becomes NULL. The attempt itself stays: who, when, how, the
 *       outcome and the rule codes carry no personal data and keep counts and limits right.</li>
 *   <li>{@code attempt_log_response.response}, the stored answer replayed for a retried
 *       Idempotency-Key, holds a copy of the notes, and answers from releases before V8 named the
 *       client in {@code summary} and carried engagement and campaign text. The notes become null,
 *       the summary a neutral line, and the legacy {@code stateChange} and {@code membershipChanges},
 *       which this release never reads, are removed. Ids, callback and closure stay, so a replay
 *       still works.</li>
 *   <li>{@code client_closure.reopen_reason}, an admin's free text from releases that could reopen
 *       a closure, becomes {@value #ERASED_TEXT}. The column is not nullable while
 *       {@code reopened_at} is set (ck_closure_reopen).</li>
 * </ul>
 *
 * {@code scheduled_callback} holds no free text. {@code domain_event.payload} and its encrypted copy
 * in {@code shared_audit_envelope} hold ids and codes only ({@code DomainEventPublisher} refuses
 * notes), and {@code event_delivery.last_error} holds exception class names.
 */
@Repository
class JdbcClientErasureAdapter implements ClientErasurePort {

    /** Stands in for erased free text where the schema requires a value. */
    static final String ERASED_TEXT = "[erased]";

    /** Replaces a stored answer's summary, which older releases wrote with the client's name. */
    static final String ERASED_SUMMARY = "Contact recorded.";

    private static final String ATTEMPT_NOTES = """
            UPDATE contact_attempt SET notes = NULL
            WHERE client_id = :clientId AND legal_entity_id = :entity AND notes IS NOT NULL
            """;

    private static final String STORED_RESPONSES = """
            WITH scrubbed AS (
                SELECT r.attempt_id,
                       jsonb_set(
                           jsonb_set(r.response #- '{effects,stateChange}' #- '{effects,membershipChanges}',
                                     '{attempt,notes}', CAST('null' AS jsonb), false),
                           '{summary}', to_jsonb(CAST(:summary AS text)), false) AS response
                FROM attempt_log_response r
                JOIN contact_attempt a ON a.attempt_id = r.attempt_id
                WHERE a.client_id = :clientId AND a.legal_entity_id = :entity
            )
            UPDATE attempt_log_response r SET response = s.response
            FROM scrubbed s
            WHERE r.attempt_id = s.attempt_id AND r.response IS DISTINCT FROM s.response
            """;

    private static final String CLOSURE_REASONS = """
            UPDATE client_closure SET reopen_reason = :erased
            WHERE client_id = :clientId AND legal_entity_id = :entity
              AND reopen_reason IS NOT NULL AND reopen_reason <> :erased
            """;

    private final NamedParameterJdbcTemplate jdbc;

    JdbcClientErasureAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Erased erase(UUID clientId, String legalEntityId) {
        MapSqlParameterSource params = new MapSqlParameterSource("clientId", clientId)
                .addValue("entity", legalEntityId)
                .addValue("summary", ERASED_SUMMARY)
                .addValue("erased", ERASED_TEXT);
        int responses = jdbc.update(STORED_RESPONSES, params);
        int notes = jdbc.update(ATTEMPT_NOTES, params);
        int closures = jdbc.update(CLOSURE_REASONS, params);
        return new Erased(notes, responses, closures);
    }
}
