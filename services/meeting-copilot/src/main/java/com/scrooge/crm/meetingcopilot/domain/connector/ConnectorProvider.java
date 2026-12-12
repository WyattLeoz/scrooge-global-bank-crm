package com.scrooge.crm.meetingcopilot.domain.connector;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * A source an Agent can connect, with the id the API and the frontend use for it. Gmail and Calendar are
 * separate connectors on purpose: each asks the Agent for only the permission it needs and can be
 * connected, revoked and reported on without touching the other. Zoom is the third: it reads the transcripts
 * of recorded meetings. The copilot reads email, calendar and Zoom transcripts and nothing else (Google Drive
 * was removed; V12 deleted any stored Drive connection, and V13 allows Zoom again).
 */
public enum ConnectorProvider {
    GMAIL("gmail", "Gmail", Family.GOOGLE),
    GOOGLE_CALENDAR("calendar", "Google Calendar", Family.GOOGLE),
    ZOOM("zoom", "Zoom", Family.ZOOM);

    /**
     * Providers that share one OAuth client and therefore one callback URL to register with the provider.
     * Google's callback ({@code /api/v1/connectors/google/callback}) is already registered and must not change;
     * Zoom has its own OAuth app and so its own ({@code /api/v1/connectors/zoom/callback}).
     */
    public enum Family {
        GOOGLE,
        ZOOM;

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
