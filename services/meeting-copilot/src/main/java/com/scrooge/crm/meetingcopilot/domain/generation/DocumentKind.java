package com.scrooge.crm.meetingcopilot.domain.generation;

/** What kind of draft a {@link GeneratedDocument} is. */
public enum DocumentKind {
    MEETING_BRIEF,
    TALKING_POINTS,
    FOLLOW_UP_EMAIL,
    CLIENT_RECAP,
    ACTION_ITEM_SUMMARY,
    PROPOSAL_OUTLINE;

    /**
     * The fixed instruction {@code DocumentReviewService.regenerate} sends for
     * this kind - the "predefined prompts or templates" the source spec calls
     * for, kept beside the kind they describe rather than in a separate map.
     */
    public String regenerationInstruction() {
        return switch (this) {
            case MEETING_BRIEF -> "Draft a fresh meeting brief: client summary, important recent changes, "
                    + "and recommended next steps, grounded only in the context above.";
            case TALKING_POINTS -> "Draft fresh talking points and questions to ask, grounded only in the context above.";
            case FOLLOW_UP_EMAIL -> "Draft a fresh follow-up email for after the meeting, grounded only in the context above.";
            case CLIENT_RECAP -> "Draft a fresh client recap, grounded only in the context above.";
            case ACTION_ITEM_SUMMARY -> "Draft a fresh action-item summary, grounded only in the context above.";
            case PROPOSAL_OUTLINE -> "Draft a fresh proposal outline, grounded only in the context above.";
        };
    }
}
