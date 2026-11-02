package com.scrooge.crm.usermanagement.infrastructure.security;

import com.scrooge.crm.usermanagement.domain.bootstrap.CallingService;
import java.net.URI;
import java.util.Collections;
import java.util.EnumSet;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Which Cognito tokens this service accepts, and who presented them.
 *
 * <p>Implements the confirmed service-to-service decision (spec section 4): a dedicated resource
 * server with the custom scope {@code user-management/authorization.check}, and a separate
 * confidential machine app client for each calling service, never shared. CRM users arrive
 * through one public app client. Client IDs are identifiers, not secrets; no client secret is
 * ever configured here.
 *
 * <p>Both token kinds come from the same user pool and share one issuer. They are told apart by
 * {@code client_id} alone, which is why a client ID may appear in exactly one role.
 *
 * @param issuerUri      the user pool issuer, {@code https://cognito-idp.<region>.amazonaws.com/<pool-id>}
 * @param humanClientId  the public app client CRM users sign in through
 * @param internalScope  scope required on {@code /internal/**}. Written without the
 *                       {@code SCOPE_} prefix Spring Security adds when it maps scopes to
 *                       authorities.
 * @param machineClients the confidential machine client of each calling service
 */
@ConfigurationProperties("crm.service-auth")
public record ServiceAuthProperties(
        URI issuerUri,
        String humanClientId,
        String internalScope,
        Map<CallingService, String> machineClients) {

    /**
     * Callers added after the original three. Optional so a User Management release can deploy
     * before the environment passes their client IDs; an unset one is simply not admitted.
     */
    private static final Set<CallingService> OPTIONAL = EnumSet.of(
            CallingService.OUTREACH_SERVICE, CallingService.CASE_SERVICE, CallingService.LAKE_AGENT);

    public ServiceAuthProperties {
        if (issuerUri == null) {
            throw new IllegalArgumentException("crm.service-auth.issuer-uri must be set");
        }
        if (!"https".equalsIgnoreCase(issuerUri.getScheme()) || issuerUri.getHost() == null) {
            throw new IllegalArgumentException("crm.service-auth.issuer-uri must be an https URL");
        }
        // Cognito's iss has no trailing slash, and the issuer check is an exact string match.
        issuerUri = URI.create(stripTrailingSlash(issuerUri.toString()));

        requireText(humanClientId, "crm.service-auth.human-client-id");
        requireText(internalScope, "crm.service-auth.internal-scope");
        if (internalScope.startsWith("SCOPE_")) {
            throw new IllegalArgumentException(
                    "configure the bare scope; Spring Security adds the SCOPE_ prefix: " + internalScope);
        }

        if (machineClients == null) {
            throw new IllegalArgumentException("crm.service-auth.machine-clients must be set");
        }
        Map<CallingService, String> clients = new EnumMap<>(CallingService.class);
        Set<String> seen = new HashSet<>();
        for (CallingService service : CallingService.values()) {
            String clientId = machineClients.get(service);
            // New integrations are opt-in. Keep the original three registrations mandatory.
            if (OPTIONAL.contains(service) && (clientId == null || clientId.isBlank())) {
                continue;
            }
            requireText(clientId, "crm.service-auth.machine-clients for " + service);
            if (!seen.add(clientId)) {
                throw new IllegalArgumentException(
                        "calling services must not share a machine client; each needs its own");
            }
            if (clientId.equals(humanClientId)) {
                throw new IllegalArgumentException(
                        "a machine client must not be the human app client, or the two callers are indistinguishable");
            }
            clients.put(service, clientId);
        }
        machineClients = Collections.unmodifiableMap(clients);
    }

    /** The service a machine client belongs to; empty for the human client or an unknown one. */
    public Optional<CallingService> callingServiceFor(String clientId) {
        return machineClients.entrySet().stream()
                .filter(client -> client.getValue().equals(clientId))
                .map(Map.Entry::getKey)
                .findFirst();
    }

    public boolean isHumanClient(String clientId) {
        return humanClientId.equals(clientId);
    }

    /** Cognito publishes the pool's signing keys at a fixed path under the issuer. */
    public URI jwkSetUri() {
        return URI.create(issuerUri + "/.well-known/jwks.json");
    }

    private static void requireText(String value, String key) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(key + " must be set");
        }
    }

    private static String stripTrailingSlash(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
