package com.scrooge.crm.meetingcopilot.domain.review;

/**
 * Whether the document version a regeneration would supersede carries an
 * agent edit. An enum rather than a boolean parameter at
 * {@code DocumentReviewPolicy.resultOfRegenerate}'s call site, per AGENTS.md.
 */
public enum EditState {
    EDITED,
    NOT_EDITED
}
