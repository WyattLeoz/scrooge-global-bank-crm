package com.scrooge.crm.meetingcopilot.infrastructure.google;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorConnectionService;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorProvider;
import com.scrooge.crm.meetingcopilot.domain.context.ContextBudget;
import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import com.scrooge.crm.meetingcopilot.domain.external.ExternalContextPort;
import com.scrooge.crm.meetingcopilot.infrastructure.connector.ConnectorRestClientConfig;
import com.scrooge.crm.meetingcopilot.infrastructure.connector.ProviderCalls;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.HtmlUtils;

/**
 * Live {@link ExternalContextPort} reading recent Gmail messages, with the <em>calling Agent's own</em>
 * Gmail connection ({@link ConnectorConnectionService}): the mailbox read is the Agent's, never a shared
 * one. A time-window query around the anchor: {@code lookback} before it to {@code lookahead} after it, from the
 * same {@link ContextBudget} the Calendar adapter and the selection policy use.
 *
 * <p><b>Client-filtered (invariant 3).</b> An Agent's mailbox holds every client's mail, so the query is
 * narrowed to the client's registered address ({@code from:/to:/cc:}), and every message that comes back
 * is checked again against its real {@code From}/{@code To}/{@code Cc} addresses - the search is a fuzzy
 * convenience, the address check is the guarantee. A client with no usable address gets nothing, never the
 * mailbox's whole window.
 *
 * <p>Failures are reported, not hidden: an unusable connection or a provider error surfaces as a
 * {@code SourceUnavailableException}, which the caller turns into "Gmail is unavailable" rather than "no
 * emails".
 *
 * <p>Uses {@code messages.list} + a per-message {@code messages.get} rather than the cheaper
 * {@code threads.list}, because {@code threads.list} has no per-thread date and this service persists
 * {@code occurredAt} to drive {@code ContextSelectionPolicy}'s relevance window - a fabricated timestamp
 * would be fabricated evidence in a feature whose point is traceable context.
 *
 * <p>ponytail: N+1 HTTP calls, bounded at {@link #MAX_MESSAGES}; a batch endpoint would cut this to two
 * calls if latency ever matters here.
 */
@Component
public class GoogleGmailExternalContextAdapter implements ExternalContextPort {

    private static final String MESSAGES_URL_TEMPLATE =
            "https://www.googleapis.com/gmail/v1/users/me/messages?q={q}&maxResults={maxResults}";
    // format=full: the body is what makes a source worth reading. The scope (gmail.readonly) already covers it.
    private static final String MESSAGE_URL_TEMPLATE = "https://www.googleapis.com/gmail/v1/users/me/messages/{id}?format=full";
    /** Most of an email's text that is kept as the item's content. The body is for context, not an archive. */
    private static final int MAX_BODY_CHARACTERS = 2000;
    /** {@code context_item.title} is VARCHAR(255); an overlong subject would fail the insert, losing the whole turn. */
    private static final int MAX_SUBJECT_CHARACTERS = 254;
    /** Newest first, so a window as wide as the budget's cannot flood the context with old mail. */
    private static final int MAX_MESSAGES = 8;

    private static final Set<String> PARTICIPANT_HEADERS = Set.of("from", "to", "cc");
    /** An address that cannot widen the search query: no whitespace, quotes, brackets or list separators. */
    private static final Pattern SAFE_ADDRESS = Pattern.compile("^[^\\s()\"'<>,;]+@[^\\s()\"'<>,;]+$");
    private static final Pattern ADDRESS_SEPARATORS = Pattern.compile("[\\s,;<>\"]+");
    /** Includes the no-break space: {@code &nbsp;} decodes to it, and plain {@code \s} does not match it. */
    private static final Pattern WHITESPACE = Pattern.compile("[\\s\\u00A0]+");
    /** What is not reading text in an HTML body: scripts, styles, comments, then every remaining tag. */
    private static final Pattern HTML_NON_TEXT = Pattern.compile(
            "(?is)<(script|style)\\b.*?</\\1\\s*>|<!--.*?-->|<[^>]*>");

    private final RestClient restClient;
    private final ConnectorConnectionService connections;
    private final ContextBudget budget;

    public GoogleGmailExternalContextAdapter(
            @Qualifier(ConnectorRestClientConfig.PROVIDER) RestClient restClient, ConnectorConnectionService connections,
            ContextBudget budget) {
        this.restClient = Objects.requireNonNull(restClient, "restClient");
        this.connections = Objects.requireNonNull(connections, "connections");
        this.budget = Objects.requireNonNull(budget, "budget");
    }

    @Override
    public boolean isAvailable(UUID agentId) {
        return connections.hasConnection(agentId, ConnectorProvider.GMAIL);
    }

    @Override
    public List<ContextCandidate> gather(UUID agentId, UUID clientId, String clientEmail, Instant anchor) {
        if (clientEmail == null || !SAFE_ADDRESS.matcher(clientEmail).matches()) {
            return List.of();
        }

        String accessToken = connections.accessToken(agentId, ConnectorProvider.GMAIL);
        // The Agent's own Gmail account, so each message's link opens there and not in the browser's first account.
        String account = connections.accountLabel(agentId, ConnectorProvider.GMAIL).orElse(null);

        MessagesResponse listResponse = ProviderCalls.call(() -> restClient.get()
                .uri(MESSAGES_URL_TEMPLATE, query(clientEmail, anchor), MAX_MESSAGES)
                .headers(headers -> headers.setBearerAuth(accessToken))
                .retrieve()
                .body(MessagesResponse.class));

        if (listResponse == null || listResponse.messages() == null) {
            return List.of();
        }

        return listResponse.messages().stream()
                .map(ref -> fetchCandidate(ref.id(), accessToken, clientEmail, account))
                .filter(Objects::nonNull)
                .toList();
    }

    private ContextCandidate fetchCandidate(String messageId, String accessToken, String clientEmail, String account) {
        MessageDetail detail = ProviderCalls.call(() -> restClient.get()
                .uri(MESSAGE_URL_TEMPLATE, messageId)
                .headers(headers -> headers.setBearerAuth(accessToken))
                .retrieve()
                .body(MessageDetail.class));

        if (detail == null || detail.internalDate() == null || !involves(detail, clientEmail)) {
            return null;
        }

        Instant occurredAt = Instant.ofEpochMilli(Long.parseLong(detail.internalDate()));
        String subject = clip(subject(detail), MAX_SUBJECT_CHARACTERS);
        String content = subject + ": " + readableText(detail);
        // Gmail's documented permalink format - a real, working deep link built from a real thread id, never
        // fabricated (Kz's explicit instruction). It names the Agent's own account, because a bare link opens in
        // the browser's first signed-in account, which is often not the one that owns the message.
        String permalink = GoogleAccountLinks.gmailThread(account, detail.threadId(), detail.id());
        return new ContextCandidate(SourceKind.GMAIL_THREAD, detail.id(), occurredAt, content, subject, permalink);
    }

    @Override
    public String toolName() {
        return "search_gmail";
    }

    /** The budget's window around the anchor, the same one the selection policy applies and the Calendar adapter asks for. */
    private String query(String clientEmail, Instant anchor) {
        long after = anchor.minus(budget.lookback()).getEpochSecond();
        long before = anchor.plus(budget.lookahead()).getEpochSecond();
        return "(from:" + clientEmail + " OR to:" + clientEmail + " OR cc:" + clientEmail + ") after:" + after + " before:" + before;
    }

    /** True only when the client's address is one of the message's real sender or recipient addresses. */
    private static boolean involves(MessageDetail detail, String clientEmail) {
        if (detail.payload() == null || detail.payload().headers() == null) {
            return false;
        }
        return detail.payload().headers().stream()
                .filter(header -> header.name() != null && header.value() != null)
                .filter(header -> PARTICIPANT_HEADERS.contains(header.name().toLowerCase(Locale.ROOT)))
                .flatMap(header -> Arrays.stream(ADDRESS_SEPARATORS.split(header.value())))
                .anyMatch(address -> address.equalsIgnoreCase(clientEmail));
    }

    /**
     * What the Agent and the model read for this message: the plain-text body, else the HTML body with its markup
     * removed, else Gmail's snippet - collapsed to single spaces and capped at {@link #MAX_BODY_CHARACTERS}.
     */
    private static String readableText(MessageDetail detail) {
        String plain = partText(detail.payload(), "text/plain");
        if (plain != null && !plain.isBlank()) {
            return clip(collapse(plain), MAX_BODY_CHARACTERS);
        }
        String html = partText(detail.payload(), "text/html");
        if (html != null && !html.isBlank()) {
            return clip(collapse(HtmlUtils.htmlUnescape(HTML_NON_TEXT.matcher(html).replaceAll(" "))), MAX_BODY_CHARACTERS);
        }
        // Gmail HTML-escapes the snippet ("I&#39;d"), unlike a text/plain body, which is literal text.
        return clip(collapse(HtmlUtils.htmlUnescape(detail.snippet() != null ? detail.snippet() : "")), MAX_BODY_CHARACTERS);
    }

    /**
     * The first part of {@code mimeType}, found depth-first through the multipart tree, base64url-decoded as UTF-8;
     * null when there is none or it cannot be decoded.
     *
     * <p>ponytail: the part's own declared charset is ignored and UTF-8 assumed; a legacy-charset message shows
     * replacement characters rather than failing. Honour the Content-Type charset if that ever matters.
     */
    private static String partText(MessagePayload part, String mimeType) {
        if (part == null) {
            return null;
        }
        if (mimeType.equalsIgnoreCase(part.mimeType()) && part.body() != null && part.body().data() != null) {
            try {
                return new String(Base64.getUrlDecoder().decode(part.body().data()), StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
        if (part.parts() != null) {
            for (MessagePayload child : part.parts()) {
                String found = partText(child, mimeType);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static String collapse(String text) {
        return WHITESPACE.matcher(text).replaceAll(" ").strip();
    }

    /** At most {@code max} characters, cut at a word boundary and marked with an ellipsis when shortened. */
    private static String clip(String text, int max) {
        if (text.length() <= max) {
            return text;
        }
        int cut = text.lastIndexOf(' ', max);
        if (cut <= 0) {
            cut = max;
            if (Character.isHighSurrogate(text.charAt(cut - 1))) {
                cut--; // never leave half an emoji at the end
            }
        }
        return text.substring(0, cut) + "…";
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
    private record MessageDetail(String id, String threadId, String snippet, String internalDate, MessagePayload payload) {
    }

    /** The message itself and each MIME part under it share this shape; {@code parts} nests for multipart mail. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record MessagePayload(String mimeType, List<MessageHeader> headers, MessagePartBody body, List<MessagePayload> parts) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record MessagePartBody(String data) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record MessageHeader(String name, String value) {
    }
}
