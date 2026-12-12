package com.scrooge.crm.meetingcopilot.domain.context;

/** Where one piece of gathered meeting context came from. */
public enum SourceKind {
    CRM_PROFILE,
    CRM_GOAL,
    CRM_NOTE,
    CRM_DOCUMENT_STATUS,
    CRM_INTERACTION,
    BANK_TRANSACTION_SUMMARY,
    GMAIL_THREAD,
    CALENDAR_EVENT,
    /**
     * The transcript of a recorded Zoom meeting the client attended, read with the Agent's own Zoom connection
     * ({@code search_zoom}). Zoom was removed in V12 and restored in V13; rows written before the removal use the
     * same kind and still load.
     */
    ZOOM_MEETING_NOTE
}
