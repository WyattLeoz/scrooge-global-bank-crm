package com.scrooge.crm.engagementoutreach.infrastructure.erasure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.scrooge.crm.engagementoutreach.domain.attempt.AttemptLogResponseRepository;
import com.scrooge.crm.engagementoutreach.domain.attempt.LogAttemptResult;
import com.scrooge.crm.engagementoutreach.domain.erasure.ClientErasure;
import com.scrooge.crm.engagementoutreach.domain.erasure.ClientErasurePort.Erased;
import com.scrooge.crm.engagementoutreach.domain.erasure.ClientErasureService;
import com.scrooge.crm.engagementoutreach.infrastructure.config.ClientErasureProperties;
import com.scrooge.crm.engagementoutreach.support.Postgres17;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.Message;

/**
 * Erasing a client on the real schema: their notes and other free text go, ids, outcomes and
 * times stay, other clients are untouched, and erasing again changes nothing. Demo mode, so the
 * served legal entity is {@code sg}; the consumer is off because no queue is configured.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class ClientErasureIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    private static final String SG = "sg";
    private static final String MAYA = "a1111111-1111-4111-8111-111111111111";
    private static final String NADIA = "c3333333-3333-4333-8333-333333333333";
    private static final Instant T0 = Instant.parse("2026-10-20T02:00:00Z");

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ClientErasureService erasures;
    @Autowired
    private AttemptLogResponseRepository responses;

    private final UUID erased = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();

    private UUID attempt(UUID client, String outcome, String notes, Instant callbackAt) {
        UUID attemptId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO contact_attempt (attempt_id, client_id, legal_entity_id, agent_id, direction, channel,
                    purpose, outcome, duration_sec, notes, callback_at, occurred_at, recorded_at, recorded_by,
                    rule_override_codes, idempotency_key, source)
                VALUES (?, ?, ?, ?, 'OUTBOUND', 'PHONE', 'RELATIONSHIP', ?, 120, ?, ?, ?, ?, ?, '{DAILY_LIMIT}', ?,
                    'AGENT')""",
                attemptId, client, SG, MAYA, outcome, notes, callbackAt == null ? null : Timestamp.from(callbackAt),
                Timestamp.from(T0), Timestamp.from(T0), MAYA, UUID.randomUUID().toString());
        return attemptId;
    }

    /** An answer as releases before V8 stored it: the client named in the summary, engagement and campaign text. */
    private void legacyResponse(UUID client, UUID attemptId, String notes) {
        jdbc.update("INSERT INTO attempt_log_response (attempt_id, response, created_at) VALUES (?, CAST(? AS jsonb), ?)",
                attemptId, """
                {"clientId":"%s","attempt":{"attemptId":"%s","occurredAt":"2026-10-20T02:00:00Z",
                 "recordedAt":"2026-10-20T02:00:00Z","agentId":"%s","direction":"OUTBOUND","channel":"PHONE",
                 "purpose":"CAMPAIGN","campaignId":"%s","outcome":"CONNECTED","durationSec":120,"notes":"%s",
                 "callbackAt":null,"ruleOverrides":["DAILY_LIMIT"],"priorityScoreAtContact":80},
                 "effects":{"stateChange":{"from":"DORMANT","to":"ACTIVE","reasonCode":"CONTACT_REACHED",
                            "reasonText":"Reached Rajesh Kumar after 7 months"},
                            "callback":null,"resolvedCallbackId":null,"closure":null,"cooldownUntil":null,
                            "membershipChanges":[{"campaignId":"%s","campaignName":"Rajesh FD push",
                                                  "from":"ELIGIBLE","to":"CONVERTED"}],
                            "warnings":["Logged despite: DAILY_LIMIT"]},
                 "summary":"Rajesh Kumar moved Dormant → Active"}"""
                        .formatted(client, attemptId, MAYA, UUID.randomUUID(), notes, UUID.randomUUID()),
                Timestamp.from(T0));
    }

    /** An answer as this release stores it, with the callback it booked. */
    private void currentResponse(UUID client, UUID attemptId, String notes, UUID callbackId, Instant dueAt) {
        jdbc.update("INSERT INTO attempt_log_response (attempt_id, response, created_at) VALUES (?, CAST(? AS jsonb), ?)",
                attemptId, """
                {"clientId":"%s","attempt":{"attemptId":"%s","occurredAt":"2026-10-20T02:00:00Z",
                 "recordedAt":"2026-10-20T02:00:00Z","agentId":"%s","direction":"OUTBOUND","channel":"PHONE",
                 "purpose":"RELATIONSHIP","outcome":"CALLBACK_REQUESTED","durationSec":120,"notes":"%s",
                 "callbackAt":"%s","ruleOverrides":["DAILY_LIMIT"]},
                 "effects":{"callback":{"callbackId":"%s","dueAt":"%s"},"resolvedCallbackId":null,"closure":null,
                            "cooldownUntil":null,"warnings":[]},
                 "summary":"Recorded a phone call: callback requested for 21 Oct 10:00."}"""
                        .formatted(client, attemptId, MAYA, notes, dueAt, callbackId, dueAt),
                Timestamp.from(T0));
    }

    private UUID callback(UUID client, UUID sourceAttemptId, Instant dueAt) {
        UUID callbackId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO scheduled_callback (callback_id, client_id, legal_entity_id, agent_id, due_at,
                    source_attempt_id, status)
                VALUES (?, ?, ?, ?, ?, ?, 'OPEN')""",
                callbackId, client, SG, MAYA, Timestamp.from(dueAt), sourceAttemptId);
        return callbackId;
    }

    /** A closure an admin reopened in an earlier release, with their free-text reason. */
    private void reopenedClosure(UUID client, String reopenReason) {
        jdbc.update("""
                INSERT INTO client_closure (closure_id, client_id, legal_entity_id, reason, closed_by, closed_at,
                    reopened_by, reopened_at, reopen_reason)
                VALUES (?, ?, ?, 'DO_NOT_CONTACT', ?, ?, ?, ?, ?)""",
                UUID.randomUUID(), client, SG, MAYA, Timestamp.from(T0), NADIA,
                Timestamp.from(T0.plus(Duration.ofDays(2))), reopenReason);
    }

    /** Two attempts, both answers, a callback and a reopened closure for each client. */
    private UUID[] seed(UUID client, String who) {
        Instant dueAt = T0.plus(Duration.ofDays(1));
        UUID connected = attempt(client, "CONNECTED", "Talked about " + who + "'s divorce settlement", null);
        legacyResponse(client, connected, "Talked about " + who + "'s divorce settlement");
        UUID asked = attempt(client, "CALLBACK_REQUESTED", "Call " + who + " after 6pm at her sister's", dueAt);
        UUID callbackId = callback(client, asked, dueAt);
        currentResponse(client, asked, "Call " + who + " after 6pm at her sister's", callbackId, dueAt);
        reopenedClosure(client, who + " gave consent on the phone");
        return new UUID[] {connected, asked, callbackId};
    }

    /** Every row of a client in the tables erasure touches, as text. */
    private String rows(UUID client) {
        return jdbc.queryForObject("""
                SELECT concat_ws(' | ',
                    (SELECT string_agg(row_to_json(a)::text, ',' ORDER BY a.attempt_id)
                       FROM contact_attempt a WHERE a.client_id = ?),
                    (SELECT string_agg(r.response::text, ',' ORDER BY r.attempt_id)
                       FROM attempt_log_response r JOIN contact_attempt a USING (attempt_id) WHERE a.client_id = ?),
                    (SELECT string_agg(row_to_json(c)::text, ',' ORDER BY c.closure_id)
                       FROM client_closure c WHERE c.client_id = ?),
                    (SELECT string_agg(row_to_json(cb)::text, ',' ORDER BY cb.callback_id)
                       FROM scheduled_callback cb WHERE cb.client_id = ?))""",
                String.class, client, client, client, client);
    }

    private ClientErasure erasure(UUID client, String legalEntityId) {
        return new ClientErasure(UUID.randomUUID(), client, legalEntityId, T0.plus(Duration.ofDays(10)));
    }

    @Test
    void erasesTheClientsFreeTextAndKeepsTheFacts() {
        UUID[] ids = seed(erased, "Mei Ling");
        seed(other, "Rajesh");
        String otherBefore = rows(other);

        ClientErasureService.Outcome outcome = erasures.erase(erasure(erased, SG));

        assertThat(outcome).isEqualTo(new ClientErasureService.Outcome(true, new Erased(2, 2, 1)));
        String after = rows(erased);
        assertThat(after).doesNotContain("Mei Ling", "Rajesh", "divorce", "sister", "consent", "stateChange",
                "membershipChanges", "FD push");

        // The attempts, their outcomes and times stay, so counts and limits still resolve.
        assertThat(jdbc.queryForList("""
                SELECT outcome FROM contact_attempt WHERE client_id = ? AND notes IS NULL ORDER BY outcome""",
                String.class, erased)).containsExactly("CALLBACK_REQUESTED", "CONNECTED");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM contact_attempt
                WHERE client_id = ? AND occurred_at = ? AND rule_override_codes = '{DAILY_LIMIT}'""",
                Long.class, erased, Timestamp.from(T0))).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT status FROM scheduled_callback WHERE callback_id = ?", String.class,
                ids[2])).isEqualTo("OPEN");
        assertThat(jdbc.queryForObject("""
                SELECT reopen_reason || ' ' || reopened_by FROM client_closure
                WHERE client_id = ? AND reopened_at IS NOT NULL""", String.class, erased))
                .isEqualTo("[erased] " + NADIA);

        // The stored answers still replay, without the notes or the name.
        LogAttemptResult legacy = responses.findById(ids[0]).orElseThrow().getResponse();
        assertThat(legacy.attempt().notes()).isNull();
        assertThat(legacy.attempt().attemptId()).isEqualTo(ids[0]);
        assertThat(legacy.summary()).isEqualTo("Contact recorded.");
        assertThat(legacy.effects().warnings()).containsExactly("Logged despite: DAILY_LIMIT");
        LogAttemptResult current = responses.findById(ids[1]).orElseThrow().getResponse();
        assertThat(current.attempt().notes()).isNull();
        assertThat(current.attempt().callbackAt()).isEqualTo(T0.plus(Duration.ofDays(1)));
        assertThat(current.effects().callback().callbackId()).isEqualTo(ids[2]);

        assertThat(rows(other)).isEqualTo(otherBefore).contains("Rajesh's divorce settlement",
                "Rajesh gave consent on the phone");
    }

    @Test
    void erasingTwiceChangesNothing() {
        seed(erased, "Mei Ling");
        seed(other, "Rajesh");
        erasures.erase(erasure(erased, SG));
        String once = rows(erased);
        String otherOnce = rows(other);

        ClientErasureService.Outcome again = erasures.erase(erasure(erased, SG));

        assertThat(again).isEqualTo(new ClientErasureService.Outcome(true, Erased.NOTHING));
        assertThat(rows(erased)).isEqualTo(once);
        assertThat(rows(other)).isEqualTo(otherOnce);
    }

    @Test
    void anotherLegalEntityChangesNothing() {
        seed(erased, "Mei Ling");
        String before = rows(erased);

        ClientErasureService.Outcome outcome = erasures.erase(erasure(erased, "my"));

        assertThat(outcome.applied()).isFalse();
        assertThat(rows(erased)).isEqualTo(before);
    }

    @Test
    void aQueuedErasureIsAppliedThenDeleted() {
        seed(erased, "Mei Ling");
        SqsClient sqs = mock(SqsClient.class);
        ClientErasureConsumer consumer = new ClientErasureConsumer(sqs,
                new ClientErasureProperties("https://sqs.ap-southeast-1.amazonaws.com/123456789012/erasure", 5, 20,
                        Duration.ofSeconds(5)), erasures);
        String body = """
                {"version":"0","id":"%s","detail-type":"client.erased","source":"crm.client-management",
                 "account":"123456789012","time":"2026-11-03T02:00:00Z","region":"ap-southeast-1","resources":[],
                 "detail":{"eventId":"%s","deduplicationKey":"client-erased:%s",
                           "data":{"clientId":"%s","legalEntityId":"sg","erasedAt":"2026-11-03T01:59:58Z"}}}"""
                .formatted(UUID.randomUUID(), UUID.randomUUID(), erased, erased);

        consumer.handle(Message.builder().messageId("m-1").receiptHandle("receipt-1").body(body).build());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM contact_attempt WHERE client_id = ? AND notes IS NOT NULL",
                Long.class, erased)).isZero();
        verify(sqs).deleteMessage(any(DeleteMessageRequest.class));
    }
}
