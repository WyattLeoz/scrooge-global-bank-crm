package com.scrooge.crm.meetingcopilot.domain.meeting;

import java.util.UUID;

/** No meeting has this ID. */
public class MeetingNotFoundException extends RuntimeException {

    private final UUID meetingId;

    public MeetingNotFoundException(UUID meetingId) {
        super("meeting not found: " + meetingId);
        this.meetingId = meetingId;
    }

    public UUID meetingId() {
        return meetingId;
    }
}
