package com.scrooge.crm.meetingcopilot.infrastructure.config;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Set;

/**
 * The one rule every outbound/inbound URL setting shares: TLS everywhere except the developer's own
 * machine. Plain http to a loopback host is how the local stand-in (services/meeting-copilot/dev)
 * replaces Cognito and the CRM services without a code switch; this check is what keeps that from ever
 * working off a developer machine.
 */
final class UrlPolicy {

    private static final Set<String> LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]");

    private UrlPolicy() {
    }

    static void requireHttpsUnlessLoopback(String value, String key) {
        URI uri;
        try {
            uri = new URI(value.trim());
        } catch (URISyntaxException e) {
            throw new IllegalStateException(key + " is not a valid URL");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        boolean ok = "https".equals(scheme) || ("http".equals(scheme) && LOOPBACK_HOSTS.contains(host));
        if (!ok || host.isEmpty()) {
            throw new IllegalStateException(key + " must be an https URL (plain http is accepted only for a loopback host)");
        }
    }
}
