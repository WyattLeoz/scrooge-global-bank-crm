package com.scrooge.crm.clientrequest.domain.notetaker;

import java.util.UUID;

/** A notetaker as the agent sees it on a meeting: {@code transcript} when it can be read into client memory. */
public record NotetakerView(UUID id, MeetingNotetaker.Status status, boolean transcript) {

    public static NotetakerView of(MeetingNotetaker notetaker) {
        return new NotetakerView(notetaker.id(), notetaker.status(), notetaker.transcriptReady());
    }
}
