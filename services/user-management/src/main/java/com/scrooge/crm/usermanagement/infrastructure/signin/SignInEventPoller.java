package com.scrooge.crm.usermanagement.infrastructure.signin;

import com.scrooge.crm.usermanagement.domain.audit.FailedSignIn;
import com.scrooge.crm.usermanagement.domain.audit.FailedSignInAuditService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads failed sign-ins from the sign-in-events queue and hands each to
 * {@link FailedSignInAuditService}.
 *
 * <p>Off unless {@code CRM_SIGNIN_EVENTS_QUEUE_URL} is set. Every task may run it: SQS gives each
 * message to one receiver at a time, and the audit key makes a redelivery converge on one record.
 *
 * <p>A message is deleted once it is recorded, or when it names no CRM user (an attempt against an
 * unknown account has nobody to record it against). One that cannot be read is left for SQS to
 * redeliver and then move to the dead-letter queue, where the alarm sees it; one whose recording
 * fails, for example while the database is unavailable, is retried after its visibility timeout.
 *
 * <p>Short polls on a fixed delay rather than long polls, because the scheduler thread is shared
 * with the other scheduled work in this service.
 */
@Component
@EnableScheduling
@ConditionalOnExpression(SignInEventsConfig.ENABLED)
public class SignInEventPoller {

    private static final Logger log = LoggerFactory.getLogger(SignInEventPoller.class);

    static final int MAX_MESSAGES = 10;
    static final int MAX_RECEIVES_PER_RUN = 10;

    private final SqsClient sqs;
    private final String queueUrl;
    private final FailedSignInAuditService failedSignIns;
    private final JsonMapper json = JsonMapper.builder().build();

    public SignInEventPoller(
            SqsClient sqs,
            @Value("${crm.signin-events.queue-url}") String queueUrl,
            FailedSignInAuditService failedSignIns) {
        this.sqs = sqs;
        this.queueUrl = queueUrl.trim();
        this.failedSignIns = failedSignIns;
    }

    @Scheduled(fixedDelayString = "${crm.signin-events.poll-interval:30s}")
    public void poll() {
        for (int receive = 0; receive < MAX_RECEIVES_PER_RUN; receive++) {
            List<Message> messages;
            try {
                messages = sqs.receiveMessage(ReceiveMessageRequest.builder()
                        .queueUrl(queueUrl)
                        .maxNumberOfMessages(MAX_MESSAGES)
                        .waitTimeSeconds(0)
                        .build()).messages();
            } catch (RuntimeException unavailable) {
                log.warn("Sign-in events queue unavailable: {}", unavailable.getClass().getSimpleName());
                return;
            }
            messages.forEach(this::handle);
            if (messages.size() < MAX_MESSAGES) {
                return;
            }
        }
    }

    void handle(Message message) {
        Optional<FailedSignIn> signIn = parse(message.body());
        if (signIn.isEmpty()) {
            log.error("Unreadable sign-in event messageId={}; left for the dead-letter queue", message.messageId());
            return;
        }
        FailedSignInAuditService.Result result;
        try {
            result = failedSignIns.record(signIn.get());
        } catch (IllegalArgumentException unusable) {
            log.error("Unusable sign-in event messageId={}; left for the dead-letter queue", message.messageId());
            return;
        } catch (RuntimeException failure) {
            // Class name only: a database exception message can quote bound values.
            log.warn("Failed sign-in eventId={} not recorded yet: {}", signIn.get().eventId(),
                    failure.getClass().getSimpleName());
            return;
        }
        if (result == FailedSignInAuditService.Result.UNKNOWN_USER) {
            log.info("Failed sign-in eventId={} names no CRM user; dropped", signIn.get().eventId());
        }
        try {
            sqs.deleteMessage(DeleteMessageRequest.builder()
                    .queueUrl(queueUrl).receiptHandle(message.receiptHandle()).build());
        } catch (RuntimeException unavailable) {
            // Redelivered later, and the audit key makes that a no-op.
            log.warn("Could not delete sign-in event eventId={}: {}", signIn.get().eventId(),
                    unavailable.getClass().getSimpleName());
        }
    }

    /** The message contract: {eventId, userName, creationDate, eventResponse, challenges, riskDecision}. */
    Optional<FailedSignIn> parse(String body) {
        try {
            JsonNode node = json.readTree(body);
            if (!node.isObject() || !"Fail".equals(text(node, "eventResponse"))) {
                return Optional.empty();
            }
            String eventId = text(node, "eventId");
            String userName = text(node, "userName");
            String creationDate = text(node, "creationDate");
            if (eventId == null || userName == null || creationDate == null) {
                return Optional.empty();
            }
            List<FailedSignIn.Challenge> challenges = new ArrayList<>();
            JsonNode listed = node.get("challenges");
            if (listed != null && listed.isArray()) {
                for (JsonNode challenge : listed) {
                    String name = text(challenge, "challengeName");
                    String response = text(challenge, "challengeResponse");
                    if (name != null && response != null) {
                        challenges.add(new FailedSignIn.Challenge(name, response));
                    }
                }
            }
            return Optional.of(new FailedSignIn(
                    eventId, userName, Instant.parse(creationDate), challenges, text(node, "riskDecision")));
        } catch (RuntimeException unreadable) {
            return Optional.empty();
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isString() && !value.asString().isBlank() ? value.asString() : null;
    }
}
