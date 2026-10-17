package com.scrooge.crm.clientrequest.domain.mailbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class GmailQueryTest {

    private static MailboxPreference preference(int days, String label, boolean skip, boolean attachments, String keywords) {
        MailboxPreference preference = MailboxPreference.defaults("agent-1");
        preference.update(days, label, skip, attachments, keywords, Instant.EPOCH);
        return preference;
    }

    @Test
    void defaultsSearchTheInboxForAWeekWithoutPromotions() {
        assertThat(GmailQuery.build(MailboxPreference.defaults("agent-1"), List.of()))
            .isEqualTo("in:inbox newer_than:7d -from:me -category:promotions -category:social");
    }

    @Test
    void everyPreferenceBecomesAQueryTerm() {
        assertThat(GmailQuery.build(preference(14, "CRM requests", false, true, "address, statement copy"), List.of("b@x.com", "A@x.com")))
            .isEqualTo("label:CRM-requests newer_than:14d -from:me has:attachment {address \"statement copy\"} from:(a@x.com OR b@x.com)");
    }

    @Test
    void keywordsCannotInjectOperators() {
        assertThat(GmailQuery.keywords("refund) OR (from:anyone, -label:x, or"))
            .containsExactly("\"refund OR from anyone\"", "\"label x\"");
    }

    @Test
    void manySendersAreLeftToServerSideMatching() {
        List<String> senders = IntStream.range(0, GmailQuery.MAX_SENDERS_IN_QUERY + 1).mapToObj(i -> "c" + i + "@x.com").toList();

        assertThat(GmailQuery.build(MailboxPreference.defaults("agent-1"), senders)).doesNotContain("from:(");
    }

    @Test
    void malformedSenderAddressesAreDropped() {
        assertThat(GmailQuery.build(MailboxPreference.defaults("agent-1"), List.of("not-an-email", "ok@x.com) OR (y")))
            .doesNotContain("from:(");
    }

    @Test
    void labelsAreValidated() {
        assertThat(GmailQuery.isValidLabel("Clients/Requests")).isTrue();
        assertThat(GmailQuery.isValidLabel("x\" OR label:y")).isFalse();
    }
}
