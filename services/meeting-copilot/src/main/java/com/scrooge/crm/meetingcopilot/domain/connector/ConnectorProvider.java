package com.scrooge.crm.meetingcopilot.domain.connector;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * A source an Agent can connect, with the id the API and the frontend use for it. Gmail and Calendar are
 * separate connectors on purpose: each asks the Agent for only the permission it needs and can be
 * connected, revoked and reported on without touching the other. They are the only two: the copilot reads
 * email and calendar and nothing else (Zoom and Google Drive were removed; V12 deleted any stored
 * connection to them).
 */
public enum ConnectorProvider {
    GMAIL("gmail", "Gmail", Family.GOOGLE),
    GOOGLE_CALENDAR("calendar", "Google Calendar", Family.GOOGLE);

    /**
     * Providers that share one OAuth client and therefore one callback URL to register with the provider.
     * Google is the only family left; it stays an enum so the registered callback path
     * ({@code /api/v1/connectors/google/callback}) is unchanged.
     */
    public enum Family {
        GOOGLE;

        /** The segment in {@code /api/v1/connectors/{family}/callback}. */
        public String pathSegment() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static Optional<Family> fromPathSegment(String segment) {
            return Arrays.stream(values()).filter(family -> family.pathSegment().equals(segment)).findFirst();
        }
    }

    private final String id;
    private final String label;
    private final Family family;

    ConnectorProvider(String id, String label, Family family) {
        this.id = id;
        this.label = label;
        this.family = family;
    }

    /** The id in URLs and in the frontend's {@code ConnectorId}. */
    public String id() {
        return id;
    }

    public String label() {
        return label;
    }

    public Family family() {
        return family;
    }

    public static Optional<ConnectorProvider> fromId(String id) {
        return Arrays.stream(values()).filter(provider -> provider.id.equals(id)).findFirst();
    }
}
