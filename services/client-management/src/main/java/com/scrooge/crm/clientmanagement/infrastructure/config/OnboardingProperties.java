package com.scrooge.crm.clientmanagement.infrastructure.config;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where onboarding documents go and where the emailed upload link points.
 *
 * <p>With the {@code aws} provider, the default, the portal URL must be set, use {@code https} and
 * name a real host: never {@code localhost} or a loopback or unspecified address. A link to the
 * Agent's own machine would reach no client, so the service refuses to start rather than email one.
 * Only the {@code local} provider, which the local profiles select, falls back to the local frontend;
 * any other provider value gets the aws checks.
 */
@ConfigurationProperties(prefix = "crm.onboarding")
public record OnboardingProperties(
    String provider,
    String region,
    String endpointUrl,
    String bucket,
    String readsQueueUrl,
    String readingsQueueUrl,
    String portalUrl
) {

    public static final String AWS_PROVIDER = "aws";
    public static final String LOCAL_PROVIDER = "local";
    public static final String LOCAL_PORTAL_URL = "http://localhost:5173/onboard/verify";

    public OnboardingProperties {
        provider = provider == null || provider.isBlank() ? AWS_PROVIDER : provider.strip().toLowerCase(Locale.ROOT);
        region = region == null || region.isBlank() ? "ap-southeast-1" : region.strip();
        bucket = bucket == null ? "" : bucket.strip();
        readsQueueUrl = readsQueueUrl == null ? "" : readsQueueUrl.strip();
        readingsQueueUrl = readingsQueueUrl == null ? "" : readingsQueueUrl.strip();
        endpointUrl = endpointUrl == null ? "" : endpointUrl.strip();
        portalUrl = portalUrl == null ? "" : portalUrl.strip();
        if (LOCAL_PROVIDER.equals(provider)) {
            portalUrl = portalUrl.isEmpty() ? LOCAL_PORTAL_URL : portalUrl;
        } else {
            requirePublicHttps(portalUrl);
        }
    }

    public boolean isAwsConfigured() {
        return !bucket.isBlank() && !readsQueueUrl.isBlank() && !readingsQueueUrl.isBlank();
    }

    private static void requirePublicHttps(String portalUrl) {
        if (portalUrl.isEmpty()) {
            throw new IllegalArgumentException(
                "crm.onboarding.portal-url (CRM_ONBOARDING_PORTAL_URL) is required with the aws onboarding provider");
        }
        URI uri;
        try {
            uri = new URI(portalUrl);
        } catch (URISyntaxException invalid) {
            throw new IllegalArgumentException("crm.onboarding.portal-url is not a valid URL", invalid);
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            throw new IllegalArgumentException("crm.onboarding.portal-url must use https with the aws onboarding provider");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("crm.onboarding.portal-url must name a host");
        }
        if (isLocalHost(host)) {
            throw new IllegalArgumentException(
                "crm.onboarding.portal-url must not point at localhost or a loopback address with the aws onboarding provider");
        }
    }

    /** localhost and its subdomains, and loopback or unspecified IP literals. Names are never resolved. */
    static boolean isLocalHost(String host) {
        String name = host.toLowerCase(Locale.ROOT);
        if (name.endsWith(".")) {
            name = name.substring(0, name.length() - 1);
        }
        if (name.equals("localhost") || name.endsWith(".localhost")) {
            return true;
        }
        if (name.startsWith("[") && name.endsWith("]")) {
            name = name.substring(1, name.length() - 1);
        }
        try {
            InetAddress address = InetAddress.ofLiteral(name);
            return address.isLoopbackAddress() || address.isAnyLocalAddress();
        } catch (IllegalArgumentException notALiteral) {
            return false;
        }
    }
}
