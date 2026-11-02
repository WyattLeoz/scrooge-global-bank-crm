package com.scrooge.crm.clientrequest.domain.meetings;

/** Why a meeting source could not answer. Messages are fixed text and never carry tokens or meeting content. */
public abstract class MeetingSourceException extends RuntimeException {

    protected MeetingSourceException(String message, Throwable cause) {
        super(message, cause);
    }

    /** The agent has not connected Google Calendar, or did not grant it. */
    public static final class NotConnected extends MeetingSourceException {
        public NotConnected(String message) {
            super(message, null);
        }
    }

    /** The source failed, timed out or rate-limited. */
    public static final class Unavailable extends MeetingSourceException {
        public Unavailable(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
