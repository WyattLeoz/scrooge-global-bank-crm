package com.scrooge.crm.clientrequest.domain.notetaker;

/** Why the notetaker could not do what the agent asked. Messages are fixed text and never carry anything said. */
public abstract class NotetakerException extends RuntimeException {

    protected NotetakerException(String message, Throwable cause) {
        super(message, cause);
    }

    /** This deployment has no notetaker. */
    public static final class Off extends NotetakerException {
        public Off() {
            super("The notetaker isn't switched on here.", null);
        }
    }

    /** No such notetaker for this agent. */
    public static final class NotFound extends NotetakerException {
        public NotFound() {
            super("That notetaker was not found.", null);
        }
    }

    /** The meeting can't have a notetaker, or not yet; the message says why. */
    public static final class NotOffered extends NotetakerException {
        public NotOffered(String message) {
            super(message, null);
        }
    }

    /** A bot is already in that call, or every bot is busy. */
    public static final class Busy extends NotetakerException {
        public Busy(String message) {
            super(message, null);
        }
    }

    /** The bot heard nothing, or its transcript has already been deleted. */
    public static final class NoTranscript extends NotetakerException {
        public NoTranscript(String message) {
            super(message, null);
        }
    }

    /** The notetaker could not be reached or failed. */
    public static final class Unavailable extends NotetakerException {
        public Unavailable(Throwable cause) {
            super("The notetaker could not be reached. Try again shortly.", cause);
        }
    }
}
