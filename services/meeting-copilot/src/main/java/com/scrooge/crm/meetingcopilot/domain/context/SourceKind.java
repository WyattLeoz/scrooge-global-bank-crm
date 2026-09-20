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
    ZOOM_MEETING_NOTE
}
