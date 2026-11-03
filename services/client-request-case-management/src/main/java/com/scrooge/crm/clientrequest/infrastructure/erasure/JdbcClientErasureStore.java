package com.scrooge.crm.clientrequest.infrastructure.erasure;

import static com.scrooge.crm.clientrequest.domain.erasure.ClientErasureStore.ERASED;
import static com.scrooge.crm.clientrequest.domain.erasure.ClientErasureStore.ERASED_NAME;

import com.scrooge.crm.clientrequest.domain.erasure.ClientErasureStore;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The erasure in SQL, as most of these columns are written once and never through their entities. Every table holding a
 * copy of a client's personal data (see migrations V1 to V28):
 *
 * <ul>
 *   <li>{@code request_case}: name, email, subject, details and the model's classification reason (it may quote the
 *       email) are blanked; the case is marked {@code client_erased_at} and its version bumped, so an agent's edit begun
 *       before the erasure fails rather than writing the old values back.</li>
 *   <li>{@code case_message}: addresses, subject, body and Message-ID header. Gmail's ids stay, so the same email is
 *       never imported again.</li>
 *   <li>{@code case_attachment}: the file name, and Gmail's attachment id so the file is never copied in again. The
 *       stored key stays: it holds only ids, and a later delivery deletes the files by it.</li>
 *   <li>{@code attachment_reading}: the fields read from the document and the not-read detail. The check outcomes stay:
 *       rule names and PASS, FAIL or UNKNOWN, no values.</li>
 *   <li>{@code case_requirement} and {@code case_event}: the agent's notes.</li>
 *   <li>{@code reply_draft_use}: the draft's text.</li>
 *   <li>{@code case_meeting_note}: title, summary, the checked facts with their quotes, and the recording link.</li>
 *   <li>{@code client_meeting_notetaker}: no personal data; a row not yet purged is marked stopped so its transcript is
 *       no longer offered and the sweep deletes it.</li>
 *   <li>{@code mailbox_client_contact}: the client's rows are deleted.</li>
 * </ul>
 *
 * Kept as they are: {@code audit_outbox} (ids and codes only), {@code case_flag}, {@code case_repeat_dismissal},
 * {@code client_meeting_debrief} (a calendar event id), {@code mail_intake_item} (Gmail ids). Client memory is not stored
 * here; it is Client Management's notes.
 */
@Component
class JdbcClientErasureStore implements ClientErasureStore {

    /** Advisory-lock key space for erasure ("ERAS"): two deliveries of one client's event run one after the other. */
    static final int LOCK_SPACE = 0x45524153;

    /** Meeting facts with nothing in them, in the shape {@code MeetingFacts} reads. */
    static final String EMPTY_FACTS = "{\"summary\":\"" + ERASED + "\",\"statements\":[],\"amounts\":[],\"agentCommitments\":[],"
        + "\"followUps\":[]}";

    private static final String CASES = "SELECT id FROM client_request.request_case WHERE client_ref = :client";

    private final JdbcClient jdbc;

    JdbcClientErasureStore(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Erased erase(String clientId, Instant instant) {
        OffsetDateTime now = OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
        jdbc.sql("SELECT pg_advisory_xact_lock(:space, hashtext(:client))").param("space", LOCK_SPACE).param("client", clientId)
            .query().listOfRows();

        int changed = update("""
            UPDATE client_request.request_case
            SET client_name = :name, client_email = NULL, subject = NULL, details = :erased, classification_reason = NULL,
                client_erased_at = COALESCE(client_erased_at, :now), updated_at = :now, version = version + 1
            WHERE client_ref = :client
              AND (client_erased_at IS NULL OR client_name <> :name OR client_email IS NOT NULL OR subject IS NOT NULL
                   OR details <> :erased OR classification_reason IS NOT NULL)""", clientId, now);
        changed += update("""
            UPDATE client_request.case_message
            SET from_address = :erased, to_address = NULL, subject = NULL, body_text = :erased, rfc_message_id = NULL
            WHERE case_id IN (%s)
              AND (from_address <> :erased OR to_address IS NOT NULL OR subject IS NOT NULL OR body_text <> :erased
                   OR rfc_message_id IS NOT NULL)""".formatted(CASES), clientId, now);
        changed += update("""
            UPDATE client_request.case_attachment SET filename = :erased, gmail_attachment_id = :erased
            WHERE case_id IN (%s) AND (filename <> :erased OR gmail_attachment_id <> :erased)""".formatted(CASES), clientId, now);
        changed += update("""
            UPDATE client_request.attachment_reading SET extraction_json = NULL, detail = NULL
            WHERE attachment_id IN (SELECT id FROM client_request.case_attachment WHERE case_id IN (%s))
              AND (extraction_json IS NOT NULL OR detail IS NOT NULL)""".formatted(CASES), clientId, now);
        changed += update("""
            UPDATE client_request.case_requirement SET note = :erased
            WHERE case_id IN (%s) AND note IS NOT NULL AND note <> :erased""".formatted(CASES), clientId, now);
        changed += update("""
            UPDATE client_request.case_event SET note = :erased
            WHERE case_id IN (%s) AND note IS NOT NULL AND note <> :erased""".formatted(CASES), clientId, now);
        changed += update("""
            UPDATE client_request.reply_draft_use SET draft_text = :erased
            WHERE case_id IN (%s) AND draft_text <> :erased""".formatted(CASES), clientId, now);
        changed += update("""
            UPDATE client_request.case_meeting_note
            SET title = :erased, summary = :erased, facts = CAST(:facts AS jsonb), source_url = NULL
            WHERE case_id IN (%s)
              AND (title <> :erased OR summary <> :erased OR facts <> CAST(:facts AS jsonb) OR source_url IS NOT NULL)"""
            .formatted(CASES), clientId, now);
        changed += update("""
            UPDATE client_request.client_meeting_notetaker SET status = 'STOPPED', ended_at = COALESCE(ended_at, :now)
            WHERE client_id = :client AND purged_at IS NULL AND status <> 'STOPPED'""", clientId, now);
        changed += update("DELETE FROM client_request.mailbox_client_contact WHERE client_id = :client", clientId, now);

        int cases = jdbc.sql("SELECT count(*) FROM client_request.request_case WHERE client_ref = :client").param("client", clientId)
            .query(Integer.class).single();
        List<String> keys = jdbc.sql("""
                SELECT stored_key FROM client_request.case_attachment WHERE case_id IN (%s) AND stored_key IS NOT NULL ORDER BY stored_key"""
                .formatted(CASES))
            .param("client", clientId).query(String.class).list();
        return new Erased(cases, changed, keys);
    }

    private int update(String sql, String clientId, OffsetDateTime now) {
        JdbcClient.StatementSpec statement = jdbc.sql(sql).param("client", clientId);
        if (sql.contains(":name")) statement = statement.param("name", ERASED_NAME);
        if (sql.contains(":erased")) statement = statement.param("erased", ERASED);
        if (sql.contains(":facts")) statement = statement.param("facts", EMPTY_FACTS);
        if (sql.contains(":now")) statement = statement.param("now", now);
        return statement.update();
    }
}
