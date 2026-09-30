package com.scrooge.crm.meetingcopilot.infrastructure.google;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import com.scrooge.crm.meetingcopilot.domain.external.ExternalContextPort;
import com.scrooge.crm.meetingcopilot.infrastructure.config.GmailProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Live {@link ExternalContextPort} reading recent Gmail messages. Same
 * shape as {@link GoogleCalendarExternalContextAdapter}: refresh-token
 * grant via {@link GoogleOAuth}, then a time-window query around
 * {@code meetingStart} - {@code clientId} is accepted by the port but
 * unused, since no client email exists anywhere in this service yet
 * (Client Service isn't built), matching the Calendar adapter's own
 * limitation.
 *
 * <p>Uses {@code messages.list} + a per-message {@code messages.get} rather
 * than the cheaper {@code threads.list}, because {@code threads.list} has
 * no per-thread date and this service persists {@code occurredAt} to drive
 * {@code ContextSelectionPolicy}'s relevance window - a fabricated
 * timestamp would be fabricated evidence in a feature whose point is
 * traceable context.
 *
 * <p>ponytail: N+1 HTTP calls, bounded at {@link #MAX_MESSAGES}; a batch
 * endpoint would cut this to two calls if latency ever matters here.
 */
@Component
public class GoogleGmailExternalContextAdapter implements ExternalContextPort {

    private static final String MESSAGES_URL_TEMPLATE =
            "https://www.googleapis.com/gmail/v1/users/me/messages?q={q}&maxResults={maxResults}";
    private static final String MESSAGE_URL_TEMPLATE =
            "https://www.googleapis.com/gmail/v1/users/me/messages/{id}?format=metadata&metadataHeaders=Subject";
    private static final Duration WINDOW_BEFORE = Duration.ofDays(7);
    private static final Duration WINDOW_AFTER = Duration.ofDays(7);
    private static final int MAX_MESSAGES = 8;

    private final RestClient restClient;
    private final GmailProperties properties;

    public GoogleGmailExternalContextAdapter(RestClient.Builder restClientBuilder, GmailProperties properties) {
        this.restClient = Objects.requireNonNull(restClientBuilder, "restClientBuilder").build();
        this.properties = Objects.requireNonNull(properties, "properties");
    }

    @Override
    public List<ContextCandidate> gather(UUID clientId, Instant meetingStart) {
        if (!properties.enabled()) {
            return List.of();
        }

        String accessToken = GoogleOAuth.fetchAccessToken(
                restClient, properties.clientId(), properties.clientSecret(), properties.refreshToken());

        MessagesResponse listResponse = restClient.get()
                .uri(MESSAGES_URL_TEMPLATE, query(meetingStart), MAX_MESSAGES)
                .header("Authorization", "Bearer " + accessToken)
                .retrieve()
                .body(MessagesResponse.class);

        if (listResponse == null || listResponse.messages() == null) {
            return List.of();
        }

        return listResponse.messages().stream()
                .map(ref -> fetchCandidate(ref.id(), accessToken))
                .filter(Objects::nonNull)
                .toList();
    }

    private ContextCandidate fetchCandidate(String messageId, String accessToken) {
        MessageDetail detail = restClient.get()
                .uri(MESSAGE_URL_TEMPLATE, messageId)
                .header("Authorization", "Bearer " + accessToken)
                .retrieve()
                .body(MessageDetail.class);

        if (detail == null || detail.internalDate() == null) {
            return null;
        }

        Instant occurredAt = Instant.ofEpochMilli(Long.parseLong(detail.internalDate()));
        String snippet = detail.snippet() != null ? detail.snippet() : "";
        String subject = subject(detail);
        String content = subject + ": " + snippet;
        // Gmail's documented permalink format - a real, working deep link built
        // from a real message id, never fabricated (Kz's explicit instruction).
        String permalink = "https://mail.google.com/mail/u/0/#all/" + detail.id();
        return new ContextCandidate(SourceKind.GMAIL_THREAD, detail.id(), occurredAt, content, subject, permalink);
    }

    @Override
    public String toolName() {
        return "search_gmail";
    }

    private static String query(Instant meetingStart) {
        long after = meetingStart.minus(WINDOW_BEFORE).getEpochSecond();
        long before = meetingStart.plus(WINDOW_AFTER).getEpochSecond();
        return "after:" + after + " before:" + before;
    }

    private static String subject(MessageDetail detail) {
        if (detail.payload() == null || detail.payload().headers() == null) {
            return "(no subject)";
        }
        return detail.payload().headers().stream()
                .filter(header -> "Subject".equalsIgnoreCase(header.name()))
                .map(MessageHeader::value)
                .findFirst()
                .orElse("(no subject)");
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record MessagesResponse(List<MessageRef> messages) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record MessageRef(String id) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record MessageDetail(String id, String snippet, String internalDate, MessagePayload payload) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record MessagePayload(List<MessageHeader> headers) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record MessageHeader(String name, String value) {
    }
}
