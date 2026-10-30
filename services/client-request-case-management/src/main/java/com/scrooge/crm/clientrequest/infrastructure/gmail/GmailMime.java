package com.scrooge.crm.clientrequest.infrastructure.gmail;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.scrooge.crm.clientrequest.domain.MailMessage;
import com.scrooge.crm.clientrequest.domain.mailbox.GmailPort;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reading Gmail's message format and writing a plain-text reply. Pure: no I/O. */
final class GmailMime {

    private static final Pattern ANGLE_ADDRESS = Pattern.compile("<\\s*([^<>\\s]+@[^<>\\s]+)\\s*>");
    private static final Pattern BARE_ADDRESS = Pattern.compile("([^\\s<>\"',;]+@[^\\s<>\"',;]+)");
    private static final int MAX_BODY_CHARS = 50_000;

    private GmailMime() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record GmailMessage(String id, String threadId, String internalDate, Part payload) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Part(String mimeType, String filename, List<Header> headers, Body body, List<Part> parts) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Header(String name, String value) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Body(String attachmentId, Long size, String data) {
    }

    static MailMessage toMailMessage(GmailMessage message) {
        Part payload = message.payload();
        List<Header> headers = payload == null || payload.headers() == null ? List.of() : payload.headers();
        String from = header(headers, "From").orElse("");
        List<MailMessage.Attachment> attachments = new ArrayList<>();
        StringBuilder plain = new StringBuilder();
        StringBuilder html = new StringBuilder();
        walk(payload, plain, html, attachments);
        boolean hasCalendarPart = hasCalendarPart(payload);
        String body = plain.length() > 0 ? plain.toString() : htmlToText(html.toString());
        if (body.length() > MAX_BODY_CHARS) {
            body = body.substring(0, MAX_BODY_CHARS);
        }
        Instant received = message.internalDate() == null ? Instant.now() : Instant.ofEpochMilli(Long.parseLong(message.internalDate()));
        return new MailMessage(
            message.id(),
            message.threadId(),
            header(headers, "Message-ID").or(() -> header(headers, "Message-Id")).orElse(null),
            address(from),
            displayName(from),
            header(headers, "To").orElse(null),
            header(headers, "Subject").orElse(""),
            body.strip(),
            received,
            attachments,
            hasCalendarPart);
    }

    /** Google Calendar invitations, updates and replies carry an iCalendar part next to the readable text. */
    private static boolean hasCalendarPart(Part part) {
        if (part == null) {
            return false;
        }
        String mimeType = part.mimeType() == null ? "" : part.mimeType().toLowerCase(Locale.ROOT);
        return mimeType.startsWith("text/calendar") || mimeType.startsWith("application/ics")
            || (part.parts() != null && part.parts().stream().anyMatch(GmailMime::hasCalendarPart));
    }

    private static void walk(Part part, StringBuilder plain, StringBuilder html, List<MailMessage.Attachment> attachments) {
        if (part == null) {
            return;
        }
        String mimeType = part.mimeType() == null ? "" : part.mimeType().toLowerCase(Locale.ROOT);
        Body body = part.body();
        boolean isFile = part.filename() != null && !part.filename().isBlank();
        if (isFile && body != null && body.attachmentId() != null) {
            attachments.add(new MailMessage.Attachment(body.attachmentId(), safeFilename(part.filename()),
                mimeType.isBlank() ? "application/octet-stream" : mimeType, body.size() == null ? 0 : body.size()));
        } else if (!isFile && body != null && body.data() != null) {
            if (mimeType.equals("text/plain")) {
                plain.append(decode(body.data())).append('\n');
            } else if (mimeType.equals("text/html")) {
                html.append(decode(body.data())).append('\n');
            }
        }
        if (part.parts() != null) {
            for (Part child : part.parts()) {
                walk(child, plain, html, attachments);
            }
        }
    }

    static Optional<String> header(List<Header> headers, String name) {
        return headers.stream().filter(h -> name.equalsIgnoreCase(h.name())).map(Header::value).findFirst();
    }

    /** The bare address of a From header, lower-cased. */
    static String address(String from) {
        Matcher angle = ANGLE_ADDRESS.matcher(from);
        if (angle.find()) {
            return angle.group(1).toLowerCase(Locale.ROOT);
        }
        Matcher bare = BARE_ADDRESS.matcher(from);
        return bare.find() ? bare.group(1).toLowerCase(Locale.ROOT) : from.strip().toLowerCase(Locale.ROOT);
    }

    static String displayName(String from) {
        int angle = from.indexOf('<');
        if (angle <= 0) {
            return null;
        }
        String name = from.substring(0, angle).strip().replaceAll("^\"|\"$", "");
        return name.isEmpty() ? null : name;
    }

    static String decode(String base64Url) {
        return new String(Base64.getUrlDecoder().decode(base64Url.replace('+', '-').replace('/', '_')), StandardCharsets.UTF_8);
    }

    static byte[] decodeBytes(String base64Url) {
        return Base64.getUrlDecoder().decode(base64Url.replace('+', '-').replace('/', '_'));
    }

    /** Readable text from an HTML-only email. Good enough to read a request; not a renderer. */
    static String htmlToText(String html) {
        return html
            .replaceAll("(?is)<(script|style)[^>]*>.*?</\\1>", " ")
            .replaceAll("(?i)<br\\s*/?>", "\n")
            .replaceAll("(?i)</(p|div|li|tr|h[1-6])>", "\n")
            .replaceAll("<[^>]+>", " ")
            .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&#39;", "'")
            .replaceAll("[ \\t]+", " ")
            .replaceAll("\\n\\s*\\n\\s*\\n+", "\n\n")
            .strip();
    }

    private static String safeFilename(String filename) {
        String cleaned = filename.replaceAll("[\\r\\n\\\\/\"]", "_").strip();
        return cleaned.length() > 200 ? cleaned.substring(0, 200) : cleaned;
    }

    /**
     * An RFC 5322 plain-text message, base64url encoded as Gmail's {@code raw} field expects. Header
     * values have line breaks removed, so nothing in a subject or address can add a header.
     */
    static String raw(GmailPort.OutgoingMail mail) {
        StringBuilder message = new StringBuilder();
        message.append("From: ").append(oneLine(mail.from())).append("\r\n");
        message.append("To: ").append(oneLine(mail.to())).append("\r\n");
        message.append("Subject: ").append(encodeHeader(oneLine(mail.subject()))).append("\r\n");
        if (mail.inReplyTo() != null && !mail.inReplyTo().isBlank()) {
            String id = oneLine(mail.inReplyTo());
            message.append("In-Reply-To: ").append(id).append("\r\n");
            message.append("References: ").append(id).append("\r\n");
        }
        message.append("MIME-Version: 1.0\r\n");
        message.append("Content-Type: text/plain; charset=UTF-8\r\n");
        message.append("Content-Transfer-Encoding: base64\r\n\r\n");
        message.append(Base64.getMimeEncoder().encodeToString(mail.body().getBytes(StandardCharsets.UTF_8))).append("\r\n");
        return Base64.getUrlEncoder().withoutPadding().encodeToString(message.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static String oneLine(String value) {
        return value == null ? "" : value.replaceAll("[\\r\\n]+", " ").strip();
    }

    private static String encodeHeader(String value) {
        boolean ascii = value.chars().allMatch(c -> c >= 0x20 && c < 0x7f);
        return ascii ? value : "=?UTF-8?B?" + Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8)) + "?=";
    }
}
