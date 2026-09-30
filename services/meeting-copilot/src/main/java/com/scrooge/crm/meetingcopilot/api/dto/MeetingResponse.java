package com.scrooge.crm.meetingcopilot.api.dto;

import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingOrigin;
import java.time.Instant;
import java.util.UUID;

/** One meeting, list form. Never the {@link Meeting} entity itself over HTTP. */
public record MeetingResponse(UUID id, String title, Instant scheduledStart, Instant scheduledEnd, MeetingOrigin origin) {

    public static MeetingResponse from(Meeting meeting) {
        return new MeetingResponse(
                meeting.id(), meeting.title(), meeting.scheduledStart(), meeting.scheduledEnd(), meeting.origin());
    }
}
