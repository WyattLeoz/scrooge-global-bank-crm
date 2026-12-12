package com.scrooge.crm.meetingcopilot.domain.meeting;

/**
 * Where a {@link Meeting} record itself came from.
 *
 * <p>Distinct from {@code SourceKind} in {@code domain/context}: this
 * describes the meeting row's own origin, not where a piece of gathered
 * context came from.
 */
public enum MeetingOrigin {
    CRM,
    CALENDAR
}
