package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.mailbox.GmailQuery;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxPreference;
import java.util.List;

/** {@code query} is the Gmail search these preferences produce, before the client-sender filter is added. */
public record MailboxPreferenceResponse(
    int lookbackDays, String label, boolean skipPromotionsAndSocial, boolean attachmentsOnly, String keywords, String query
) {

    public static MailboxPreferenceResponse from(MailboxPreference p) {
        return new MailboxPreferenceResponse(p.lookbackDays(), p.label(), p.skipPromotionsAndSocial(), p.attachmentsOnly(),
            p.keywords(), GmailQuery.build(p, List.of()));
    }
}
