package com.scrooge.crm.clientrequest.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.documents.DocumentPipelinePort;
import com.scrooge.crm.clientrequest.domain.documents.DocumentReadingService;
import com.scrooge.crm.clientrequest.domain.documents.ReaderResult;
import com.scrooge.crm.clientrequest.domain.erasure.ClientErasureRequest;
import com.scrooge.crm.clientrequest.domain.erasure.ClientErasureService;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerPort;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Erasing a client against the real schema (V1 to V28): every table is scanned afterwards, so a copy of the client's
 * name, email, phone, address or NRIC left in any column, including one a later migration adds and the erasure forgets,
 * fails this test.
 */
@SpringBootTest
@ActiveProfiles("local")
@Testcontainers(disabledWithoutDocker = true)
class ClientErasureIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    /** The erased client's personal data, as it was spread over cases, emails, files, readings, drafts and notes. */
    private static final List<String> ERASED_PII = List.of("Tan Ah Kow", "ahkow.tan@example.com", "+65 9123 4567",
        "12 Orchard Road", "S1234567D");
    /** Another client's, which must stay. */
    private static final List<String> KEPT_PII = List.of("Lim Bee Hoon", "beehoon.lim@example.com", "+65 8765 4321",
        "88 Bukit Timah Road", "T7654321J");

    @MockitoBean DocumentPipelinePort documents;
    @MockitoBean NotetakerPort notetaker;

    @Autowired ClientErasureService erasure;
    @Autowired DocumentReadingService readings;
    @Autowired DataSource dataSource;

    private JdbcClient jdbc;
    private final Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);

    @Test
    void everyCopyOfTheClientsPersonalDataIsBlankedTheirFilesDeletedAndTheirCasesKept() {
        jdbc = JdbcClient.create(dataSource);
        when(documents.isEnabled()).thenReturn(true);
        when(notetaker.isEnabled()).thenReturn(true);
        when(notetaker.purge(anyString())).thenReturn(true);
        UUID erased = UUID.randomUUID();
        UUID kept = UUID.randomUUID();
        Seeded tan = seed(erased, ERASED_PII, "tan");
        Seeded lim = seed(kept, KEPT_PII, "lim");
        assertThat(everything()).contains(ERASED_PII).contains(KEPT_PII);

        ClientErasureService.Result result = erasure.erase(new ClientErasureRequest(UUID.randomUUID(), erased, "sg", now));

        String after = everything();
        for (String value : ERASED_PII) {
            assertThat(after.toLowerCase(Locale.ROOT)).as("%s left behind", value).doesNotContain(value.toLowerCase(Locale.ROOT));
        }
        assertThat(after).contains(KEPT_PII);
        assertThat(result.cases()).isEqualTo(2);
        assertThat(result.changedRows()).isPositive();
        assertThat(result.filesDeleted()).isEqualTo(1);
        assertThat(result.transcriptsDeleted()).isEqualTo(1);
        verify(documents).delete(tan.storedKey());
        verify(documents, never()).delete(lim.storedKey());
        verify(notetaker).purge("bot-tan");
        verify(notetaker, never()).purge("bot-lim");

        // The cases stay, with their ids, statuses and times, and say the client was erased.
        assertThat(jdbc.sql("SELECT status, client_name, client_erased_at IS NOT NULL AS erased FROM client_request.request_case"
                + " WHERE client_ref = :c ORDER BY case_number").param("c", erased.toString()).query().listOfRows())
            .extracting(row -> row.get("status") + "/" + row.get("client_name") + "/" + row.get("erased"))
            .containsExactly("IN_REVIEW/Erased client/true", "NEW/Erased client/true");
        assertThat(count("SELECT count(*) FROM client_request.case_message WHERE case_id IN (:ids)", tan.caseIds())).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM client_request.case_attachment WHERE stored_key = :k", Map.of("k", tan.storedKey())))
            .isEqualTo(1);
        assertThat(count("SELECT count(*) FROM client_request.request_case WHERE client_ref = :c AND client_erased_at IS NULL",
            Map.of("c", kept.toString()))).isEqualTo(1);
        // Its contact copies are gone; the other client's stay.
        assertThat(count("SELECT count(*) FROM client_request.mailbox_client_contact WHERE client_id = :c", Map.of("c", erased.toString())))
            .isZero();
        assertThat(count("SELECT count(*) FROM client_request.mailbox_client_contact WHERE client_id = :c", Map.of("c", kept.toString())))
            .isEqualTo(1);
        // The transcript was deleted and is no longer offered; the debrief answer (an event id) and the audit trail stay.
        assertThat(jdbc.sql("SELECT status, purged_at IS NOT NULL AS purged FROM client_request.client_meeting_notetaker WHERE client_id = :c")
                .param("c", erased.toString()).query().singleRow())
            .containsEntry("status", "STOPPED").containsEntry("purged", true);
        assertThat(count("SELECT count(*) FROM client_request.client_meeting_debrief WHERE client_id = :c", Map.of("c", erased.toString())))
            .isEqualTo(1);
        assertThat(count("SELECT count(*) FROM client_request.audit_outbox WHERE client_id = :c AND action = 'CASE_CREATED'",
            Map.of("c", erased.toString()))).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM client_request.audit_outbox WHERE client_id = :c AND action = 'CASE_CLIENT_DATA_ERASED'",
            Map.of("c", erased.toString()))).isEqualTo(1);
        // The case page and checks still read an erased reading and meeting note.
        assertThat(jdbc.sql("SELECT facts::text FROM client_request.case_meeting_note WHERE case_id = :c").param("c", tan.caseIds().get(0))
            .query(String.class).single()).contains("\"statements\": []");

        // Erasing again (the event delivered twice) changes nothing, and still asks for the files to be deleted.
        clearInvocations(documents, notetaker);
        ClientErasureService.Result again = erasure.erase(new ClientErasureRequest(UUID.randomUUID(), erased, "sg", now));

        assertThat(again.changedRows()).isZero();
        assertThat(everything()).isEqualTo(after);
        verify(documents).delete(tan.storedKey());
        verify(notetaker, never()).purge(anyString());

        // A reader result that arrives after the erasure does not bring back what was read.
        readings.apply(ReaderResult.parse("""
            {"key":"%s","status":"READ","model":"test-model",
             "extraction":{"kind":"UTILITY_BILL","names":["Tan Ah Kow"],"address":"12 Orchard Road"}}""".formatted(tan.storedKey())));
        assertThat(everything()).isEqualTo(after);
    }

    record Seeded(List<UUID> caseIds, String storedKey) {
    }

    /** One client's data in every table that holds it, written as the service writes it. */
    private Seeded seed(UUID clientId, List<String> pii, String tag) {
        String name = pii.get(0);
        String email = pii.get(1);
        String phone = pii.get(2);
        String address = pii.get(3);
        String nric = pii.get(4);
        UUID agent = UUID.randomUUID();
        OffsetDateTime at = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);

        UUID emailCase = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO client_request.request_case (id, case_number, category, client_name, client_ref, details, status,
                    assigned_user_id, version, created_at, updated_at, source, client_email, subject, source_thread_id, received_at,
                    classified_by, classification_confidence, classification_reason, external_request_id, due_at)
                VALUES (:id, :number, 'PERSONAL_DETAILS_CHANGE', :name, :client, :details, 'IN_REVIEW', :agent, 0, :at, :at, 'GMAIL',
                    :email, :subject, :thread, :at, 'test-model', 0.90, :reason, :external, :at)""")
            .param("id", emailCase).param("number", "CASE-" + tag + "-1").param("name", name).param("client", clientId.toString())
            .param("details", "Please change my address to " + address + ". NRIC " + nric + ", phone " + phone + ".")
            .param("agent", agent).param("at", at).param("email", email).param("subject", "New address for " + name)
            .param("thread", "thread-" + tag).param("reason", "The client gives a new address, " + address)
            .param("external", "gmail:gm-" + tag + "-1").update();
        UUID manualCase = UUID.randomUUID();
        if (pii == ERASED_PII) {
            jdbc.sql("""
                    INSERT INTO client_request.request_case (id, case_number, category, client_name, client_ref, details, status,
                        assigned_user_id, version, created_at, updated_at)
                    VALUES (:id, :number, 'TRANSACTION_DISPUTE', :name, :client, :details, 'NEW', :agent, 3, :at, :at)""")
                .param("id", manualCase).param("number", "CASE-" + tag + "-2").param("name", name).param("client", clientId.toString())
                .param("details", name + " disputes a charge; call back on " + phone).param("agent", agent).param("at", at).update();
        }

        jdbc.sql("""
                INSERT INTO client_request.case_event (id, case_id, event_type, actor_id, note, occurred_at)
                VALUES (:id, :case, 'EDITED', 'agent', :note, :at)""")
            .param("id", UUID.randomUUID()).param("case", emailCase).param("note", "Called " + name + " on " + phone).param("at", at)
            .update();
        jdbc.sql("""
                INSERT INTO client_request.case_message (id, case_id, direction, gmail_message_id, rfc_message_id, from_address,
                    to_address, subject, body_text, occurred_at)
                VALUES (:id, :case, 'INBOUND', :gmail, :rfc, :from, 'agent@bank.example', :subject, :body, :at)""")
            .param("id", UUID.randomUUID()).param("case", emailCase).param("gmail", "gm-" + tag + "-1").param("rfc", "<1." + email + ">")
            .param("from", email).param("subject", "New address for " + name)
            .param("body", "Hi, I am " + name + ". I moved to " + address + ". NRIC " + nric + ".").param("at", at).update();
        jdbc.sql("""
                INSERT INTO client_request.case_message (id, case_id, direction, gmail_message_id, from_address, to_address, subject,
                    body_text, occurred_at, sent_by)
                VALUES (:id, :case, 'OUTBOUND', :gmail, 'agent@bank.example', :to, :subject, :body, :at, 'agent')""")
            .param("id", UUID.randomUUID()).param("case", emailCase).param("gmail", "gm-" + tag + "-2").param("to", email)
            .param("subject", "Re: New address for " + name).param("body", "Dear " + name + ", we will update " + address + ".")
            .param("at", at).update();

        UUID attachment = UUID.randomUUID();
        String storedKey = "cases/" + emailCase + "/" + attachment;
        jdbc.sql("""
                INSERT INTO client_request.case_attachment (id, case_id, gmail_message_id, gmail_attachment_id, filename, mime_type,
                    size_bytes, received_at, stored_key)
                VALUES (:id, :case, :gmail, 'att-1', :filename, 'application/pdf', 1000, :at, :key)""")
            .param("id", attachment).param("case", emailCase).param("gmail", "gm-" + tag + "-1")
            .param("filename", name + " NRIC " + nric + ".pdf").param("at", at).param("key", storedKey).update();
        jdbc.sql("""
                INSERT INTO client_request.attachment_reading (attachment_id, status, document_type, kind, extraction_json, model,
                    check_outcomes, detail, read_at)
                VALUES (:id, 'READ', 'ADDRESS_PROOF', 'UTILITY_BILL', :extraction, 'test-model', '{"NAME_MATCHES":"PASS"}', :detail, :at)""")
            .param("id", attachment)
            .param("extraction", "{\"kind\":\"UTILITY_BILL\",\"names\":[\"" + name + "\"],\"address\":\"" + address
                + "\",\"foundAt\":{\"address\":\"" + address + " #05-01\"}}")
            .param("detail", "Addressed to " + name).param("at", at).update();
        jdbc.sql("""
                INSERT INTO client_request.case_requirement (id, case_id, code, position, status, attachment_id, note, updated_by,
                    updated_at)
                VALUES (:id, :case, 'PROOF_OF_ADDRESS', 1, 'RECEIVED', :attachment, :note, 'agent', :at)""")
            .param("id", UUID.randomUUID()).param("case", emailCase).param("attachment", attachment)
            .param("note", "Checked NRIC " + nric).param("at", at).update();
        jdbc.sql("""
                INSERT INTO client_request.reply_draft_use (id, case_id, agent_id, generated_by, model, warning_count, draft_text,
                    drafted_at)
                VALUES (:id, :case, 'agent', 'model', 'test-model', 0, :draft, :at)""")
            .param("id", UUID.randomUUID()).param("case", emailCase)
            .param("draft", "Dear " + name + ", your address is now " + address + ".").param("at", at).update();
        jdbc.sql("""
                INSERT INTO client_request.case_meeting_note (id, case_id, provider, external_meeting_id, calendar_event_id, title,
                    started_at, duration_seconds, source_url, summary, facts, model_id, added_by, added_at)
                VALUES (:id, :case, 'NOTETAKER', :meeting, 'event-1', :title, :at, 600, :url, :summary, CAST(:facts AS jsonb),
                    'test-model', 'agent', :at)""")
            .param("id", UUID.randomUUID()).param("case", emailCase).param("meeting", "meeting-" + tag)
            .param("title", "Call with " + name).param("url", "https://meet.example/" + email).param("at", at)
            .param("summary", name + " moved to " + address)
            .param("facts", "{\"summary\":\"" + name + " moved\",\"statements\":[{\"type\":\"REQUEST\",\"quote\":\"my number is "
                + phone + "\",\"atSeconds\":12}],\"amounts\":[],\"agentCommitments\":[],\"followUps\":[\"Write to " + address + "\"]}")
            .update();

        jdbc.sql("""
                INSERT INTO client_request.client_meeting_notetaker (id, agent_id, event_id, client_id, bot_id, status,
                    consent_confirmed_by, consent_confirmed_at, sent_at, ended_at)
                VALUES (:id, 'agent', :event, :client, :bot, 'ENDED', 'agent', :at, :at, :at)""")
            .param("id", UUID.randomUUID()).param("event", "event-" + tag).param("client", clientId.toString())
            .param("bot", "bot-" + tag).param("at", at).update();
        jdbc.sql("""
                INSERT INTO client_request.client_meeting_debrief (id, agent_id, event_id, client_id, outcome, recorded_at)
                VALUES (:id, 'agent', :event, :client, 'DEBRIEFED', :at)""")
            .param("id", UUID.randomUUID()).param("event", "event-" + tag).param("client", clientId.toString()).param("at", at).update();
        for (String agentId : pii == ERASED_PII ? List.of("agent-a", "agent-b") : List.of("agent-a")) {
            jdbc.sql("""
                    INSERT INTO client_request.mailbox_client_contact (id, agent_id, client_id, client_name, email)
                    VALUES (:id, :agent, :client, :name, :email)""")
                .param("id", UUID.randomUUID()).param("agent", agentId).param("client", clientId.toString()).param("name", name)
                .param("email", email).update();
        }
        jdbc.sql("""
                INSERT INTO client_request.audit_outbox (event_id, idempotency_key, case_id, client_id, action, actor_id, occurred_at)
                VALUES (:id, :key, :case, :client, 'CASE_CREATED', 'agent', :at)""")
            .param("id", UUID.randomUUID()).param("key", "case-event:" + tag).param("case", emailCase)
            .param("client", clientId.toString()).param("at", at).update();

        return new Seeded(pii == ERASED_PII ? List.of(emailCase, manualCase) : List.of(emailCase), storedKey);
    }

    /** Every row of every table in the schema, as text, in a fixed order. */
    private String everything() {
        List<String> tables = jdbc.sql("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = 'client_request' AND table_type = 'BASE TABLE' AND table_name <> 'flyway_schema_history'
                ORDER BY table_name""")
            .query(String.class).list();
        return tables.stream()
            .map(table -> table + ":\n" + jdbc.sql("SELECT coalesce(string_agg(t::text, E'\\n' ORDER BY t::text), '') FROM client_request."
                + table + " t").query(String.class).single())
            .collect(Collectors.joining("\n"));
    }

    private int count(String sql, Map<String, ?> params) {
        return jdbc.sql(sql).params(params).query(Integer.class).single();
    }

    private int count(String sql, List<UUID> ids) {
        return jdbc.sql(sql).param("ids", ids).query(Integer.class).single();
    }
}
