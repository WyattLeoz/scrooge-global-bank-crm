package com.scrooge.crm.clientrequest.domain.mailbox;

import com.scrooge.crm.clientrequest.domain.CaseValidationException;
import java.time.Clock;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MailboxPreferenceService {

    private final MailboxPreferenceRepository preferences;
    private final Clock clock;

    public MailboxPreferenceService(MailboxPreferenceRepository preferences, Clock clock) {
        this.preferences = preferences;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public MailboxPreference forAgent(String agentId) {
        return preferences.findById(agentId).orElseGet(() -> MailboxPreference.defaults(agentId));
    }

    @Transactional
    public MailboxPreference update(String agentId, int lookbackDays, String label, boolean skipPromotionsAndSocial,
                                    boolean attachmentsOnly, String keywords) {
        if (lookbackDays < 1 || lookbackDays > 90) {
            throw new CaseValidationException("lookbackDays", "Look back between 1 and 90 days");
        }
        if (!GmailQuery.isValidLabel(label)) {
            throw new CaseValidationException("label", "A label may use letters, numbers, spaces and - _ . / & only, up to 100 characters");
        }
        if (keywords != null && keywords.length() > 500) {
            throw new CaseValidationException("keywords", "Keywords may be up to 500 characters");
        }
        List<String> terms = GmailQuery.keywords(keywords);
        MailboxPreference preference = forAgent(agentId);
        preference.update(lookbackDays, blankToNull(label), skipPromotionsAndSocial, attachmentsOnly,
            terms.isEmpty() ? null : String.join(", ", terms.stream().map(t -> t.replace("\"", "")).toList()), clock.instant());
        return preferences.save(preference);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
