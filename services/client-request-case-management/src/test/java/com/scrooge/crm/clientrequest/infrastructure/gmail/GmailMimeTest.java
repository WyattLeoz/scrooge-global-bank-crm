package com.scrooge.crm.clientrequest.infrastructure.gmail;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientrequest.domain.MailMessage;
import com.scrooge.crm.clientrequest.domain.mailbox.GmailPort;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;

class GmailMimeTest {

    private static String b64(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void readsHeadersPlainTextAndAttachmentsFromAMultipartMessage() {
        GmailMime.GmailMessage message = new GmailMime.GmailMessage("m1", "t1", "1760666400000",
            new GmailMime.Part("multipart/mixed", "", List.of(
                new GmailMime.Header("From", "\"Lim Mei Ling\" <Mei@Example.com>"),
                new GmailMime.Header("To", "agent@bank.example"),
                new GmailMime.Header("Subject", "Change of address"),
                new GmailMime.Header("Message-ID", "<abc@mail.example.com>")),
                null,
                List.of(
                    new GmailMime.Part("multipart/alternative", "", List.of(), null, List.of(
                        new GmailMime.Part("text/plain", "", List.of(), new GmailMime.Body(null, 10L, b64("I moved.\nNew address below.")), null),
                        new GmailMime.Part("text/html", "", List.of(), new GmailMime.Body(null, 10L, b64("<p>I moved.</p>")), null))),
                    new GmailMime.Part("application/pdf", "bill.pdf", List.of(), new GmailMime.Body("att-1", 2048L, null), null))));

        MailMessage mail = GmailMime.toMailMessage(message);

        assertThat(mail.fromAddress()).isEqualTo("mei@example.com");
        assertThat(mail.fromName()).isEqualTo("Lim Mei Ling");
        assertThat(mail.subject()).isEqualTo("Change of address");
        assertThat(mail.rfcMessageId()).isEqualTo("<abc@mail.example.com>");
        assertThat(mail.bodyText()).isEqualTo("I moved.\nNew address below.");
        assertThat(mail.attachments()).containsExactly(new MailMessage.Attachment("att-1", "bill.pdf", "application/pdf", 2048));
        assertThat(mail.receivedAt().toEpochMilli()).isEqualTo(1760666400000L);
    }

    @Test
    void fallsBackToHtmlWithTagsRemoved() {
        GmailMime.GmailMessage message = new GmailMime.GmailMessage("m1", "t1", "0", new GmailMime.Part("text/html", "",
            List.of(new GmailMime.Header("From", "a@x.com")), new GmailMime.Body(null, 1L, b64("<div>Hello<br>there &amp; bye</div><style>p{}</style>")), null));

        assertThat(GmailMime.toMailMessage(message).bodyText()).isEqualTo("Hello\nthere & bye");
    }

    @Test
    void aCalendarPartMarksTheMessageAsAnInvitation() {
        GmailMime.GmailMessage invitation = new GmailMime.GmailMessage("m1", "t1", "0", new GmailMime.Part("multipart/mixed", "",
            List.of(new GmailMime.Header("From", "a@x.com")), null, List.of(
                new GmailMime.Part("text/plain", "", List.of(), new GmailMime.Body(null, 1L, b64("You are invited")), null),
                new GmailMime.Part("text/calendar; method=REQUEST", "", List.of(), new GmailMime.Body(null, 1L, b64("BEGIN:VCALENDAR")), null))));
        GmailMime.GmailMessage plain = new GmailMime.GmailMessage("m2", "t2", "0", new GmailMime.Part("text/plain", "",
            List.of(new GmailMime.Header("From", "a@x.com")), new GmailMime.Body(null, 1L, b64("Hello")), null));

        assertThat(GmailMime.toMailMessage(invitation).hasCalendarPart()).isTrue();
        assertThat(GmailMime.toMailMessage(plain).hasCalendarPart()).isFalse();
    }

    @Test
    void aReplyIsThreadedAndCannotGainHeaders() {
        String raw = GmailMime.raw(new GmailPort.OutgoingMail("agent@bank.example", "mei@example.com\r\nBcc: evil@x.com",
            "Re: Change of address", "Please send your NRIC.", "t1", "<abc@mail.example.com>"));

        String decoded = new String(Base64.getUrlDecoder().decode(raw), StandardCharsets.UTF_8);
        assertThat(decoded).contains("To: mei@example.com Bcc: evil@x.com\r\n");
        assertThat(decoded).doesNotContain("\r\nBcc:");
        assertThat(decoded).contains("In-Reply-To: <abc@mail.example.com>\r\n", "References: <abc@mail.example.com>\r\n");
        String body = decoded.substring(decoded.indexOf("\r\n\r\n") + 4).strip();
        assertThat(new String(Base64.getMimeDecoder().decode(body), StandardCharsets.UTF_8)).isEqualTo("Please send your NRIC.");
    }

    @Test
    void nonAsciiSubjectsAreEncoded() {
        String raw = GmailMime.raw(new GmailPort.OutgoingMail("a@x.com", "b@x.com", "Re: 地址变更", "ok", null, null));

        assertThat(new String(Base64.getUrlDecoder().decode(raw), StandardCharsets.UTF_8)).contains("Subject: =?UTF-8?B?");
    }
}
