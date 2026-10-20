package com.scrooge.crm.meetingcopilot.infrastructure.security;

import com.scrooge.crm.meetingcopilot.domain.access.StaffReadScope;
import com.scrooge.crm.meetingcopilot.infrastructure.config.CrmProperties;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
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

    String currentRole() { return currentRole(bearer()); }

    String currentRole(String authorization) {
        Profile profile = http.get().uri(users + "/api/v1/me").header(HttpHeaders.AUTHORIZATION, authorization)
            .retrieve().body(Profile.class);
        if (profile == null || !"ACTIVE".equals(profile.status()) ||
            !Set.of("AGENT", "ADMIN", "ROOT_ADMIN").contains(profile.role() == null ? "" : profile.role())) {
            throw new org.springframework.web.client.HttpClientErrorException(org.springframework.http.HttpStatus.FORBIDDEN);
        }
        return profile.role();
    }

    @Override public boolean isAdministrator() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) return false;
        Object role = attributes.getRequest().getAttribute(StaffReadGuard.ROLE);
        return "GET".equals(attributes.getRequest().getMethod()) && ("ADMIN".equals(role) || "ROOT_ADMIN".equals(role));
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
    @JsonIgnoreProperties(ignoreUnknown = true) record Profile(String role, String status) {}
    @JsonIgnoreProperties(ignoreUnknown = true) record Client(String clientId) {}
    @JsonIgnoreProperties(ignoreUnknown = true) record Page(int totalPages) {}
    @JsonIgnoreProperties(ignoreUnknown = true) record ClientPage(List<Client> items, Page page) {}
}
