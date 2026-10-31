package com.scrooge.crm.clientrequest.infrastructure.gmail;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.scrooge.crm.clientrequest.domain.MailMessage;
import com.scrooge.crm.clientrequest.domain.mailbox.GmailPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxException;
import com.scrooge.crm.clientrequest.infrastructure.config.GmailProperties;
import com.scrooge.crm.clientrequest.infrastructure.config.HttpClientConfig;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/** The Gmail REST API (v1), called with the agent's own access token. */
@Component
class GmailRestAdapter implements GmailPort {

    private static final int PAGE_SIZE = 100;

    private final RestClient http;
    private final String base;

    GmailRestAdapter(@Qualifier(HttpClientConfig.OUTBOUND) RestClient http, GmailProperties properties) {
        this.http = http;
        this.base = properties.apiBaseUrl() + "/gmail/v1/users/me";
    }

    @Override
    public List<String> searchMessageIds(String accessToken, String query, int max) {
        List<String> ids = new ArrayList<>();
        String pageToken = null;
        do {
            String token = pageToken;
            int size = Math.min(PAGE_SIZE, max - ids.size());
            ListResponse page = call(() -> http.get()
                .uri(base + "/messages?q={q}&maxResults={size}" + (token == null ? "" : "&pageToken={token}"),
                    token == null ? Map.of("q", query, "size", size) : Map.of("q", query, "size", size, "token", token))
                .headers(h -> h.setBearerAuth(accessToken))
                .retrieve().body(ListResponse.class));
            if (page == null || page.messages() == null) {
                break;
            }
            page.messages().forEach(m -> ids.add(m.id()));
            pageToken = page.nextPageToken();
        } while (pageToken != null && ids.size() < max);
        return ids.size() > max ? ids.subList(0, max) : ids;
    }

    @Override
    public MailMessage message(String accessToken, String messageId) {
        GmailMime.GmailMessage message = call(() -> http.get()
            .uri(base + "/messages/{id}?format=full", messageId)
            .headers(h -> h.setBearerAuth(accessToken))
            .retrieve().body(GmailMime.GmailMessage.class));
        if (message == null) {
            throw new MailboxException.Unavailable("Gmail returned no message", null);
        }
        return GmailMime.toMailMessage(message);
    }

    @Override
    public byte[] attachment(String accessToken, String messageId, String attachmentId) {
        AttachmentResponse response = call(() -> http.get()
            .uri(base + "/messages/{id}/attachments/{attachmentId}", messageId, attachmentId)
            .headers(h -> h.setBearerAuth(accessToken))
            .retrieve().body(AttachmentResponse.class));
        if (response == null || response.data() == null) {
            throw new MailboxException.Unavailable("Gmail returned no attachment", null);
        }
        return GmailMime.decodeBytes(response.data());
    }

    @Override
    public String send(String accessToken, OutgoingMail mail) {
        SendRequest request = new SendRequest(GmailMime.raw(mail), mail.threadId());
        SendResponse response = call(() -> http.post()
            .uri(base + "/messages/send")
            .headers(h -> h.setBearerAuth(accessToken))
            .contentType(MediaType.APPLICATION_JSON)
            .body(request)
            .retrieve().body(SendResponse.class));
        if (response == null || response.id() == null) {
            throw new MailboxException.Unavailable("Gmail did not confirm the email was sent", null);
        }
        return response.id();
    }

    private static <T> T call(Supplier<T> request) {
        try {
            return request.get();
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            if (status == 401) {
                throw new MailboxException.Revoked(e);
            }
            // 403 is usually a rate limit or a missing scope, not a revoked grant.
            throw new MailboxException.Unavailable("Gmail answered " + status, e);
        } catch (RestClientException e) {
            throw new MailboxException.Unavailable("Gmail could not be reached", e);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ListResponse(List<MessageRef> messages, String nextPageToken) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record MessageRef(String id, String threadId) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record AttachmentResponse(String data, Long size) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record SendRequest(String raw, String threadId) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record SendResponse(String id, String threadId) {
    }
}
