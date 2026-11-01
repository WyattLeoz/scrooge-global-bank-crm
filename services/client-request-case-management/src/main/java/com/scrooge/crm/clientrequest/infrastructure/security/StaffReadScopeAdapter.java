package com.scrooge.crm.clientrequest.infrastructure.security;

import com.scrooge.crm.clientrequest.domain.StaffReadScope;
import com.scrooge.crm.clientrequest.infrastructure.config.CrmProperties;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** All client visibility is delegated to Client Management with the original validated bearer. */
@Component
public class StaffReadScopeAdapter implements StaffReadScope {
    private final RestClient http;
    private final String users;
    private final String clients;
    @org.springframework.beans.factory.annotation.Autowired
    public StaffReadScopeAdapter(CrmProperties properties,
        @Value("${crm.staff-access.user-management-base-url:${USER_MANAGEMENT_URL:http://localhost:8081}}") String users) {
        this(createHttp(), users, properties.clientManagementBaseUrl());
    }

    StaffReadScopeAdapter(RestClient http, String users, String clients) {
        this.http = http;
        this.users = users;
        this.clients = clients;
    }

    private static RestClient createHttp() {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build());
        factory.setReadTimeout(Duration.ofSeconds(5));
        return RestClient.builder().requestFactory(factory).build();
    }

    Staff currentStaff() { return currentStaff(bearer()); }

    /** The caller's live role, and their User Management id: cases record it beside the Cognito subject. */
    Staff currentStaff(String authorization) {
        Profile profile = http.get().uri(users + "/api/v1/me").header(HttpHeaders.AUTHORIZATION, authorization)
            .retrieve().body(Profile.class);
        if (profile == null || profile.id() == null || !"ACTIVE".equals(profile.status()) ||
            !Set.of("AGENT", "ADMIN", "ROOT_ADMIN").contains(profile.role() == null ? "" : profile.role())) {
            throw new org.springframework.web.client.HttpClientErrorException(org.springframework.http.HttpStatus.FORBIDDEN);
        }
        return new Staff(profile.role(), profile.id());
    }

    String currentRole(String authorization) { return currentStaff(authorization).role(); }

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
        Set<String> ids = new HashSet<>();
        for (int page = 0; page < 1000; page++) {
            ClientPage result = http.get().uri(clients + "/api/v1/clients?page=" + page + "&size=100")
                .header(HttpHeaders.AUTHORIZATION, bearer()).retrieve().body(ClientPage.class);
            if (result == null || result.items() == null || result.page() == null) throw new IllegalStateException("Invalid client scope");
            for (Client client : result.items()) ids.add(client.clientId());
            if (page + 1 >= result.page().totalPages()) return Set.copyOf(ids);
        }
        throw new IllegalStateException("Client scope pagination exceeded");
    }

    @Override public boolean canReadClient(String id) {
        if (!isAdministrator() || id == null || !id.matches("[0-9a-fA-F-]{36}")) return false;
        try {
            http.get().uri(clients + "/api/v1/clients/" + id).header(HttpHeaders.AUTHORIZATION, bearer()).retrieve().toBodilessEntity();
            return true;
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 404 || e.getStatusCode().value() == 403) return false;
            throw e;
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
    @JsonIgnoreProperties(ignoreUnknown = true) record Profile(UUID id, String role, String status) {}
    record Staff(String role, UUID userId) {}
    @JsonIgnoreProperties(ignoreUnknown = true) record Client(String clientId) {}
    @JsonIgnoreProperties(ignoreUnknown = true) record Page(int totalPages) {}
    @JsonIgnoreProperties(ignoreUnknown = true) record ClientPage(List<Client> items, Page page) {}
}
