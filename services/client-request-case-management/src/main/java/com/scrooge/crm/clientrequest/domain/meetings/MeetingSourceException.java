package com.scrooge.crm.clientrequest.domain.meetings;

/** Why a meeting source could not answer. Messages are fixed text and never carry keys or meeting content. */
public abstract class MeetingSourceException extends RuntimeException {

    protected MeetingSourceException(String message, Throwable cause) {
        super(message, cause);
    }

    /** The agent has not connected this source, or Google Calendar was not granted. */
    public static final class NotConnected extends MeetingSourceException {
        public NotConnected(String message) {
            super(message, null);
        }
    }

    /** The source refused the agent key. */
    public static final class Rejected extends MeetingSourceException {
        public Rejected(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** The source failed, timed out or rate-limited. */
    public static final class Unavailable extends MeetingSourceException {
        public Unavailable(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
