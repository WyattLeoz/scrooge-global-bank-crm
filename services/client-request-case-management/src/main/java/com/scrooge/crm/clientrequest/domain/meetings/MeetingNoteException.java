package com.scrooge.crm.clientrequest.domain.meetings;

/** Why a meeting note could not be added. Messages are fixed text and never carry meeting content. */
public abstract class MeetingNoteException extends RuntimeException {

    protected MeetingNoteException(String message) {
        super(message);
    }

    /** Reading a meeting needs the AI model and this deployment has it switched off. */
    public static final class ModelOff extends MeetingNoteException {
        public ModelOff() {
            super("Meeting notes need the AI model, which is switched off here. Nothing was saved.");
        }
    }

    /** The model's answers could not be used, or nothing says which speaker is the agent. */
    public static final class Unreadable extends MeetingNoteException {
        public Unreadable() {
            super("Could not read this meeting. Nothing was saved.");
        }
    }

    /** No speaker in the meeting goes by the client's name, so nothing they said can be told apart. */
    public static final class ClientNotHeard extends MeetingNoteException {
        public ClientNotHeard() {
            super("No one in this meeting spoke under the client's name, so their words could not be told apart. Nothing was saved.");
        }
    }

    /** The meeting is not with the case's client. */
    public static final class NotClientMeeting extends MeetingNoteException {
        public NotClientMeeting() {
            super("That meeting does not include this case's client.");
        }
    }

    /** No client email is known, so no meeting can be matched to the client. */
    public static final class NoClientEmail extends MeetingNoteException {
        public NoClientEmail() {
            super("This case has no client email, so its meetings cannot be matched.");
        }
    }
}