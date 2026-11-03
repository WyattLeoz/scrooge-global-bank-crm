package com.scrooge.crm.clientrequest.domain.notetaker;

import java.time.Instant;
import java.util.UUID;

/**
 * A notetaker as the agent sees it on a meeting: {@code transcript} when it can be read into client memory, and
 * {@code note} when the bot dropped out of the call, saying to upload the call's transcript instead.
 */
public record NotetakerView(UUID id, MeetingNotetaker.Status status, boolean transcript, String note) {

    static final String LEFT = "The notetaker left the call before the meeting was due to end. If the call went on, "
        + "upload its transcript when you debrief.";
    static final String UNREACHED = "The notetaker can't be reached, so it may have left the call. If it has, upload the "
        + "call's transcript when you debrief.";

    public static NotetakerView of(MeetingNotetaker notetaker) {
        return new NotetakerView(notetaker.id(), notetaker.status(), notetaker.transcriptReady(), null);
    }

    /** As the agent sees it on a meeting due to end at {@code meetingEnds}. */
    public static NotetakerView of(MeetingNotetaker notetaker, Instant meetingEnds, Instant now) {
        String note = switch (notetaker.dropped(meetingEnds, now)) {
            case LEFT -> LEFT;
            case UNREACHED -> UNREACHED;
            case NO -> null;
        };
        return new NotetakerView(notetaker.id(), notetaker.status(), notetaker.transcriptReady(), note);
    }
}
