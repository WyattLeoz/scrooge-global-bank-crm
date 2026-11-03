package com.scrooge.crm.clientrequest.infrastructure.security;

import com.scrooge.crm.clientrequest.domain.DependencyUnavailableException;
import com.scrooge.crm.clientrequest.domain.StaffReadScope;
import com.scrooge.crm.clientrequest.infrastructure.resilience.CircuitBreakerConfiguration;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import com.scrooge.crm.clientrequest.infrastructure.config.CrmProperties;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * All client visibility is delegated to Client Management with the original validated bearer, so it decides
 * what this Agent or Admin may see and audits the read as them. The staff role comes from {@link StaffReadGuard}.
 * Calls go through Client Management's circuit breaker. Any failure to get Client Management's answer, an open
 * breaker included, is a {@link DependencyUnavailableException} (503): a client is never visible by default.
 */
@Component
public class StaffReadScopeAdapter implements StaffReadScope {
    private final RestClient http;
    private final String clients;
    private final CircuitBreaker breaker;
    @org.springframework.beans.factory.annotation.Autowired
    public StaffReadScopeAdapter(CrmProperties properties, CircuitBreakerRegistry breakers) {
        this(createHttp(), properties.clientManagementBaseUrl(), breakers);
    }

    StaffReadScopeAdapter(RestClient http, String clients, CircuitBreakerRegistry breakers) {
        this.http = http;
        this.clients = clients;
        this.breaker = breakers.circuitBreaker(CircuitBreakerConfiguration.CLIENT_MANAGEMENT);
    }

    private static RestClient createHttp() {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build());
        factory.setReadTimeout(Duration.ofSeconds(5));
        return RestClient.builder().requestFactory(factory).build();
    }

    @Override public Optional<UUID> userId() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) return Optional.empty();
        return attributes.getRequest().getAttribute(StaffReadGuard.USER_ID) instanceof UUID id ? Optional.of(id) : Optional.empty();
    }

    @Override public boolean isAdministrator() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) return false;
        Object role = attributes.getRequest().getAttribute(StaffReadGuard.ROLE);
        return "GET".equals(attributes.getRequest().getMethod()) && ("ADMIN".equals(role) || "ROOT_ADMIN".equals(role));
    }

    @Override public boolean isAdministratorCaller() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) return false;
        Object role = attributes.getRequest().getAttribute(StaffReadGuard.ROLE);
        return "ADMIN".equals(role) || "ROOT_ADMIN".equals(role);
    }

    @Override public Set<String> clientIds() {
        if (!isAdministrator()) return Set.of();
        String bearer = bearer();
        Set<String> ids = new HashSet<>();
        for (int page = 0; page < 1000; page++) {
            int current = page;
            ClientPage result = guarded(() -> http.get().uri(clients + "/api/v1/clients?page=" + current + "&size=100")
                .header(HttpHeaders.AUTHORIZATION, bearer).retrieve().body(ClientPage.class));
            if (result == null || result.items() == null || result.page() == null) {
                throw new DependencyUnavailableException("Client Management gave no usable client scope", null);
            }
            for (Client client : result.items()) ids.add(client.clientId());
            if (page + 1 >= result.page().totalPages()) return Set.copyOf(ids);
        }
        throw new IllegalStateException("Client scope pagination exceeded");
    }

    @Override public boolean canReadClient(String id) {
        if (!isAdministrator() || id == null || !id.matches("[0-9a-fA-F-]{36}")) return false;
        String bearer = bearer();
        return guarded(() -> {
            try {
                http.get().uri(clients + "/api/v1/clients/" + id).header(HttpHeaders.AUTHORIZATION, bearer).retrieve().toBodilessEntity();
                return true;
            } catch (RestClientResponseException e) {
                if (e.getStatusCode().value() == 404 || e.getStatusCode().value() == 403) return false;
                throw e;
            }
        });
    }

    /** Client Management's answer, or 503: an open breaker, a timeout or an error never grants or widens access. */
    private <T> T guarded(Supplier<T> call) {
        try {
            return breaker.executeSupplier(call);
        } catch (RuntimeException e) {
            throw new DependencyUnavailableException("Client Management could not confirm which clients you may see", e);
        }
    }

    private static String bearer() {
        if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken jwt)
            return "Bearer " + jwt.getToken().getTokenValue();
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            String header = attributes.getRequest().getHeader(HttpHeaders.AUTHORIZATION);
            if (header != null && header.startsWith("Bearer ")) return header;
        }
        throw new IllegalStateException("No validated staff bearer");
    }
    @JsonIgnoreProperties(ignoreUnknown = true) record Client(String clientId) {}
    @JsonIgnoreProperties(ignoreUnknown = true) record Page(int totalPages) {}
    @JsonIgnoreProperties(ignoreUnknown = true) record ClientPage(List<Client> items, Page page) {}
}
