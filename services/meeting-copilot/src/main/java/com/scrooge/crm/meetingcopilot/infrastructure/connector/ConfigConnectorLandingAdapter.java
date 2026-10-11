package com.scrooge.crm.meetingcopilot.infrastructure.connector;

import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorConnectionService.Failure;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorLandingPort;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorProvider;
import com.scrooge.crm.meetingcopilot.infrastructure.config.OAuthProperties;
import java.net.URI;
import java.util.Objects;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Sends the Agent back to the Connectors screen of the frontend named by
 * {@code CRM_COPILOT_FRONTEND_BASE_URL}. The target is configuration, never taken from the request, so the
 * callback cannot be turned into an open redirect.
 */
@Component
class ConfigConnectorLandingAdapter implements ConnectorLandingPort {

    private static final String PAGE = "/app/meetings/connectors";

    private final OAuthProperties properties;

    ConfigConnectorLandingAdapter(OAuthProperties properties) {
        this.properties = Objects.requireNonNull(properties, "properties");
    }

    @Override
    public URI connected(ConnectorProvider provider) {
        return page().queryParam("connected", provider.id()).build().toUri();
    }

    @Override
    public URI failed(ConnectorProvider.Family family, Failure failure) {
        UriComponentsBuilder page = page().queryParam("connect_error", family.pathSegment());
        if (failure == Failure.PERMISSION_MISSING) {
            page.queryParam("reason", "permission");
        }
        return page.build().toUri();
    }

    private UriComponentsBuilder page() {
        String base = properties.frontendBaseUrl() == null ? "" : properties.frontendBaseUrl().trim();
        return UriComponentsBuilder.fromUriString((base.endsWith("/") ? base.substring(0, base.length() - 1) : base) + PAGE);
    }
}
