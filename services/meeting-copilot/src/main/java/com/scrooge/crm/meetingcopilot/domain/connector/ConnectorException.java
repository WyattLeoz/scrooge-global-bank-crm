package com.scrooge.crm.meetingcopilot.domain.connector;

/**
 * Things that go wrong between an Agent and a provider's OAuth server. Messages are fixed text: never a
 * provider response body, a code, a state value or a token, because exceptions end up in logs.
 */
public abstract class ConnectorException extends RuntimeException {

    protected ConnectorException(String message) {
        super(message);
    }

    protected ConnectorException(String message, Throwable cause) {
        super(message, cause);
    }

    /** The id in the URL names no connector. */
    public static final class UnknownConnectorException extends ConnectorException {

        public UnknownConnectorException() {
            super("no such connector");
        }
    }

    /** This deployment has no OAuth client registered for the provider. */
    public static final class NotConfiguredException extends ConnectorException {

        public NotConfiguredException(ConnectorProvider provider) {
            super(provider.label() + " is not configured in this environment");
        }
    }

    /** The provider refused the code or granted no offline access. */
    public static final class RejectedException extends ConnectorException {

        public RejectedException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** The Agent connected but withheld a permission this connector cannot work without. */
    public static final class PermissionMissingException extends ConnectorException {

        public PermissionMissingException(ConnectorProvider provider) {
            super(provider.label() + " was connected without a permission it needs");
        }
    }

    /** The provider says the saved refresh token is no longer valid: revoked, expired or rotated away. */
    public static final class RevokedException extends ConnectorException {

        public RevokedException(ConnectorProvider provider) {
            super(provider.label() + " refused the saved permission");
        }
    }
}
