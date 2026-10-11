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
     * Retired: Zoom was removed, nothing gathers or offers this any more. It stays only because
     * {@code context_item.source_kind} and {@code source_reference.source_kind} are stored as text and rows
     * written while Zoom existed must still load; without it, reading an old conversation or document would
     * fail on the unknown value. The screen shows such a source as a plain citation.
     */
    ZOOM_MEETING_NOTE
}
