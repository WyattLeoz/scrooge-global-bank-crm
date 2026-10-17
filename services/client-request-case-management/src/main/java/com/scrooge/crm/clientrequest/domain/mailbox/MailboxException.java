package com.scrooge.crm.clientrequest.domain.mailbox;

/** Why a mailbox operation could not go ahead. Messages are fixed text and never carry tokens or mail content. */
public abstract class MailboxException extends RuntimeException {

    protected MailboxException(String message, Throwable cause) {
        super(message, cause);
    }

    /** This deployment has no Google OAuth client or encryption key. */
    public static final class NotConfigured extends MailboxException {
        public NotConfigured() {
            super("Gmail is not configured for this deployment", null);
        }
    }

    /** The agent has not connected Gmail. */
    public static final class NotConnected extends MailboxException {
        public NotConnected() {
            super("Connect your Gmail first", null);
        }
    }

    /** Google no longer accepts the saved permission; the agent must reconnect. */
    public static final class Revoked extends MailboxException {
        public Revoked(Throwable cause) {
            super("Gmail needs reconnecting", cause);
        }
    }

    public static final class Rejected extends MailboxException {
        public Rejected(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public static final class PermissionMissing extends MailboxException {
        public PermissionMissing() {
            super("Gmail permission was not granted", null);
        }
    }

    /** Gmail failed, timed out or rate-limited. */
    public static final class Unavailable extends MailboxException {
        public Unavailable(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** Client Management could not say which clients are the agent's. */
    public static final class DirectoryUnavailable extends MailboxException {
        public DirectoryUnavailable(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
