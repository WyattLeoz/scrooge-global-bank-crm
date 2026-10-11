package com.scrooge.crm.documentverification.application;

import com.scrooge.crm.documentverification.api.ApiFailure;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

@Component @Profile("!dev & !tester")
public class LiveAccess implements Ports.Access {
    private final Machine user;
    private final Machine client;
    private final JsonMapper json;
    private final RestClient http;
    public LiveAccess(Environment env, JsonMapper json) {
        this.json = json;
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build());
        factory.setReadTimeout(Duration.ofSeconds(5));
        http = RestClient.builder().requestFactory(factory).build();
        user = machine(env, "USER_MANAGEMENT"); client = machine(env, "CLIENT_MANAGEMENT");
    }
    private Machine machine(Environment env, String prefix) {
        return new Machine(env.getRequiredProperty(prefix+"_BASE_URL"), env.getRequiredProperty(prefix+"_TOKEN_URL"),
            env.getRequiredProperty(prefix+"_CLIENT_ID"), env.getRequiredProperty(prefix+"_CLIENT_SECRET"), env.getRequiredProperty(prefix+"_SCOPE"));
    }
    public UUID authorize(Authentication authentication, UUID clientId, String action) {
        if (!(authentication.getPrincipal() instanceof Jwt jwt)) throw new ApiFailure(401, "Access token required");
        String origin = jwt.getClaimAsString("origin_jti");
        Object authTime = jwt.getClaim("auth_time");
        if (origin == null || origin.isBlank() || !(authTime instanceof Number time) || jwt.getSubject() == null)
            throw new ApiFailure(401, "Session claims required");
        try {
            var decision = post(user, "/internal/v1/authorization-checks", Map.of("subject", jwt.getSubject(), "originJti", origin,
                "authTime", Instant.ofEpochSecond(time.longValue()).toString(), "activityEligible", action.equals("SUBMIT_DOCUMENT_ANALYSIS"),
                "userInitiated", action.equals("SUBMIT_DOCUMENT_ANALYSIS")));
            if (Boolean.FALSE.equals(decision.get("granted"))) throw new ApiFailure(403, "Current user or session denied");
            if (!Boolean.TRUE.equals(decision.get("granted"))) throw new IllegalArgumentException("Invalid authorization response");
            UUID actor = UUID.fromString((String) decision.get("userId"));
            var access = post(client, "/internal/v1/document-analysis-access-checks",
                Map.of("actorId", actor, "clientId", clientId, "action", action));
            if (Boolean.FALSE.equals(access.get("allowed"))) throw new ApiFailure(403, "Client access denied");
            if (!Boolean.TRUE.equals(access.get("allowed"))) throw new IllegalArgumentException("Invalid access response");
            return actor;
        } catch (ApiFailure error) { throw error; }
        catch (Exception error) { throw new ApiFailure(503, "Authorization dependency unavailable"); }
    }
    @SuppressWarnings("unchecked")
    private Map<String,Object> post(Machine target, String path, Map<String,Object> body) {
        String response = http.post().uri(target.base + path).headers(h -> h.setBearerAuth(target.token()))
            .contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(String.class);
        return json.readValue(response, Map.class);
    }
    private final class Machine {
        final String base, tokenUrl, id, secret, scope;
        String cached;
        Instant expiry = Instant.EPOCH;
        Machine(String base, String tokenUrl, String id, String secret, String scope) {
            if (!"https".equals(URI.create(base).getScheme()) || !"https".equals(URI.create(tokenUrl).getScheme()))
                throw new IllegalArgumentException("Production authorization endpoints require HTTPS");
            this.base=base.replaceAll("/+$", ""); this.tokenUrl=tokenUrl; this.id=id; this.secret=secret; this.scope=scope;
        }
        @SuppressWarnings("unchecked")
        synchronized String token() {
            if (cached != null && Instant.now().isBefore(expiry)) return cached;
            String form = "grant_type=client_credentials&scope="+URLEncoder.encode(scope, StandardCharsets.UTF_8);
            String response = http.post().uri(tokenUrl).headers(h -> h.setBasicAuth(id, secret))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().body(String.class);
            var value = json.readValue(response, Map.class);
            if (!"Bearer".equalsIgnoreCase((String)value.get("token_type")) || !(value.get("expires_in") instanceof Number seconds)
                || seconds.longValue() <= 30 || !(value.get("access_token") instanceof String access) || access.isBlank())
                throw new IllegalArgumentException("Invalid machine token response");
            cached = access; expiry = Instant.now().plusSeconds(seconds.longValue()-30); return cached;
        }
    }
}
