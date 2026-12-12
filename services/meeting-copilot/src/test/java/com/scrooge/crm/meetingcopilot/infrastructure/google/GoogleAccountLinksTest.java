package com.scrooge.crm.meetingcopilot.infrastructure.google;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Pure string rules: no network, no Spring. Every link rule has a case that applies it and one that declines it. */
class GoogleAccountLinksTest {

    @Test
    void aGmailLinkNamesTheConnectedAccountAndOpensTheThreadNotTheMessage() {
        assertThat(GoogleAccountLinks.gmailThread("agent@example.com", "thr-1", "msg-1"))
                .isEqualTo("https://mail.google.com/mail/?authuser=agent%40example.com#all/thr-1");
    }

    @Test
    void anAddressIsUrlEncodedSoAPlusOrAnAtSignCannotChangeTheLink() {
        assertThat(GoogleAccountLinks.gmailThread("a+b@example.com", "thr-1", "msg-1"))
                .contains("authuser=a%2Bb%40example.com#all/thr-1");
        assertThat(GoogleAccountLinks.withAccount("https://www.google.com/calendar/event?eid=abc", "a+b@example.com"))
                .isEqualTo("https://www.google.com/calendar/event?eid=abc&authuser=a%2Bb%40example.com");
    }

    @Test
    void aGmailLinkFallsBackToTheMessageIdWhenTheApiGaveNoThreadId() {
        assertThat(GoogleAccountLinks.gmailThread("agent@example.com", null, "msg-1"))
                .isEqualTo("https://mail.google.com/mail/?authuser=agent%40example.com#all/msg-1");
        assertThat(GoogleAccountLinks.gmailThread("agent@example.com", " ", "msg-1")).endsWith("#all/msg-1");
    }

    @Test
    void withoutAConnectedAccountAGmailLinkIsTheOldOneInsteadOfAFailure() {
        String old = "https://mail.google.com/mail/u/0/#all/msg-1";

        assertThat(GoogleAccountLinks.gmailThread(null, "thr-1", "msg-1")).isEqualTo(old);
        assertThat(GoogleAccountLinks.gmailThread("", "thr-1", "msg-1")).isEqualTo(old);
        assertThat(GoogleAccountLinks.gmailThread("  ", "thr-1", "msg-1")).isEqualTo(old);
    }

    @Test
    void theAccountIsAppendedWithAQuestionMarkOrAnAmpersandWhicheverFits() {
        assertThat(GoogleAccountLinks.withAccount("https://www.google.com/calendar/event", "agent@example.com"))
                .isEqualTo("https://www.google.com/calendar/event?authuser=agent%40example.com");
        assertThat(GoogleAccountLinks.withAccount("https://www.google.com/calendar/event?eid=abc", "agent@example.com"))
                .isEqualTo("https://www.google.com/calendar/event?eid=abc&authuser=agent%40example.com");
    }

    @Test
    void theAccountGoesBeforeAFragmentNotAfterIt() {
        assertThat(GoogleAccountLinks.withAccount("https://example.test/page?x=1#section", "agent@example.com"))
                .isEqualTo("https://example.test/page?x=1&authuser=agent%40example.com#section");
    }

    @Test
    void aLinkThatAlreadyNamesAnAccountIsLeftAlone() {
        String named = "https://www.google.com/calendar/event?eid=abc&authuser=someone%40else.com";

        assertThat(GoogleAccountLinks.withAccount(named, "agent@example.com")).isEqualTo(named);
    }

    @Test
    void withNoLinkOrNoAccountTheLinkIsReturnedUnchanged() {
        assertThat(GoogleAccountLinks.withAccount(null, "agent@example.com")).isNull();
        assertThat(GoogleAccountLinks.withAccount("https://example.test/x?y=1", null)).isEqualTo("https://example.test/x?y=1");
        assertThat(GoogleAccountLinks.withAccount("https://example.test/x?y=1", "  ")).isEqualTo("https://example.test/x?y=1");
    }
}
