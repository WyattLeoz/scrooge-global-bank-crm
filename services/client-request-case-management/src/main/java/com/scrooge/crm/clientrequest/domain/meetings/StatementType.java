package com.scrooge.crm.clientrequest.domain.meetings;

import com.scrooge.crm.clientrequest.domain.RequirementCode;
import java.util.Optional;

/** What a client said in a meeting that matters to a case. Some answer a checklist item; the rest show on the note only. */
public enum StatementType {

    NEW_DETAILS(RequirementCode.NEW_DETAILS_STATED),
    DISPUTE_REASON(RequirementCode.DISPUTE_REASON),
    CARD_STATUS(RequirementCode.CARD_STATUS),
    TRANSACTION_DETAILS(RequirementCode.TRANSACTION_DETAILS),
    DOCUMENT_PROMISED(null),
    OTHER(null);

    private final RequirementCode requirement;

    StatementType(RequirementCode requirement) {
        this.requirement = requirement;
    }

    /** The checklist item a statement of this type is evidence for, if any. */
    public Optional<RequirementCode> requirement() {
        return Optional.ofNullable(requirement);
    }
}
