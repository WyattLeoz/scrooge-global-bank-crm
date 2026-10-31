package com.scrooge.crm.clientrequest.domain.memory;

/** Why a conversation could not be read for client memory. Messages are fixed text and never carry what was said. */
public abstract class ClientMemoryException extends RuntimeException {

    protected ClientMemoryException(String message) {
        super(message);
    }

    /** Reading needs the AI model and this deployment has it switched off. */
    public static final class ModelOff extends ClientMemoryException {
        public ModelOff() {
            super("Client memory needs the AI model, which is switched off here. Add notes by hand instead.");
        }
    }

    /** Two answers in a row could not be used. */
    public static final class Unreadable extends ClientMemoryException {
        public Unreadable() {
            super("Could not read this. Try again, or add notes by hand.");
        }
    }

    /** The model could not be reached. */
    public static final class Unavailable extends ClientMemoryException {
        public Unavailable() {
            super("The AI model could not be reached. Try again shortly.");
        }
    }
}
