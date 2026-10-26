package com.scrooge.crm.clientrequest.domain;

import java.util.Arrays;
import java.util.List;

/**
 * What a case of each category needs before an agent may approve it. A general enquiry needs nothing.
 *
 * <p>For a personal details change the client's old details are not asked for: they are already on
 * the client's record, which the agent compares against the new details.
 */
public enum RequirementCode {

    NEW_DETAILS_STATED(RequestCategory.PERSONAL_DETAILS_CHANGE,
        "New details stated",
        "The request says exactly which details change and what the new values are."),
    IDENTITY_DOCUMENT(RequestCategory.PERSONAL_DETAILS_CHANGE,
        "Identity document",
        "A copy of the client's government-issued photo ID (front and back) or passport."),
    PROOF_OF_NEW_DETAILS(RequestCategory.PERSONAL_DETAILS_CHANGE,
        "Proof of the new details",
        "Address: a utility bill, bank or telco statement, or tenancy agreement dated within the last 3 months. "
            + "Name: a marriage certificate or deed poll. Phone or email: not needed, mark as not applicable."),

    TRANSACTION_DETAILS(RequestCategory.TRANSACTION_DISPUTE,
        "Transaction details",
        "The date, amount and merchant of each disputed transaction."),
    STATEMENT(RequestCategory.TRANSACTION_DISPUTE,
        "Statement",
        "The account or card statement showing the disputed transaction."),
    DISPUTE_REASON(RequestCategory.TRANSACTION_DISPUTE,
        "Reason for the dispute",
        "For example: not recognised, wrong amount, charged twice, or goods or services not received."),
    CARD_STATUS(RequestCategory.TRANSACTION_DISPUTE,
        "Card status",
        "Whether the card is lost, stolen or still with the client. A lost or stolen card must be blocked first.");

    private final RequestCategory category;
    private final String label;
    private final String guidance;

    RequirementCode(RequestCategory category, String label, String guidance) {
        this.category = category;
        this.label = label;
        this.guidance = guidance;
    }

    public static List<RequirementCode> forCategory(RequestCategory category) {
        return Arrays.stream(values()).filter(code -> code.category == category).toList();
    }

    public RequestCategory category() {
        return category;
    }

    public String label() {
        return label;
    }

    public String guidance() {
        return guidance;
    }
}
