package com.scrooge.crm.meetingcopilot.domain.context;

import java.util.UUID;

/** No context snapshot exists yet for this meeting. */
public class SnapshotNotFoundException extends RuntimeException {

    private final UUID meetingId;

    public SnapshotNotFoundException(UUID meetingId) {
        super("no context snapshot for meeting: " + meetingId);
        this.meetingId = meetingId;
    }

    public UUID meetingId() {
        return meetingId;
    }
}
