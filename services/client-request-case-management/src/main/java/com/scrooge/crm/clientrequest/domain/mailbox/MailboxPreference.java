package com.scrooge.crm.clientrequest.domain.mailbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** What an agent wants fetched from their Gmail. Turned into a search query by {@link GmailQuery}. */
@Entity
@Table(name = "mailbox_preference")
public class MailboxPreference {

    @Id
    @Column(name = "agent_id")
    private String agentId;

    @Column(name = "lookback_days", nullable = false)
    private int lookbackDays;

    // Null to search the whole inbox rather than one label.
    @Column
    private String label;

    @Column(name = "skip_promotions_and_social", nullable = false)
    private boolean skipPromotionsAndSocial;

    @Column(name = "attachments_only", nullable = false)
    private boolean attachmentsOnly;

    // Null for none. Space-separated words or quoted phrases; any of them must appear.
    @Column
    private String keywords;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected MailboxPreference() {
    }

    public static MailboxPreference defaults(String agentId) {
        MailboxPreference preference = new MailboxPreference();
        preference.agentId = agentId;
        preference.lookbackDays = 7;
        preference.skipPromotionsAndSocial = true;
        preference.attachmentsOnly = false;
        return preference;
    }

    public void update(int lookbackDays, String label, boolean skipPromotionsAndSocial, boolean attachmentsOnly, String keywords, Instant now) {
        this.lookbackDays = lookbackDays;
        this.label = label;
        this.skipPromotionsAndSocial = skipPromotionsAndSocial;
        this.attachmentsOnly = attachmentsOnly;
        this.keywords = keywords;
        this.updatedAt = now;
    }

    public String agentId() {
        return agentId;
    }

    public int lookbackDays() {
        return lookbackDays;
    }

    public String label() {
        return label;
    }

    public boolean skipPromotionsAndSocial() {
        return skipPromotionsAndSocial;
    }

    public boolean attachmentsOnly() {
        return attachmentsOnly;
    }

    public String keywords() {
        return keywords;
    }
}
