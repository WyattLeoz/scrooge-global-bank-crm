package com.scrooge.crm.meetingcopilot.infrastructure.crm;

import com.scrooge.crm.meetingcopilot.domain.access.AgentClientAccessPort;
import com.scrooge.crm.meetingcopilot.domain.access.CrmUnavailableException;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * The real access check (invariant 1): an Agent is assigned a client exactly
 * when client-management lets that Agent's own token read it. Client-management
 * enforces the owner and the live ACTIVE-AGENT check itself, and answers 404
 * for a client that is missing, deleted or someone else's - so this adapter
 * has no ownership logic of its own to get wrong.
 *
 * <p>Fails closed: "could not verify" (CRM down, slow, or any answer other than
 * a clear yes/no) throws {@link CrmUnavailableException} and is never treated
 * as assigned.
 *
 * <p>Each check is a profile read, so client-management records a READ audit
 * entry for it. That is accurate - the Agent's copilot did read the profile -
 * but it means one chat turn can leave several.
 */
@Component
public class RestAgentClientAccessAdapter implements AgentClientAccessPort {

    private final RestClient clientManagement;

    public RestAgentClientAccessAdapter(@Qualifier(CrmRestClientConfig.CLIENT_MANAGEMENT) RestClient clientManagement) {
        this.clientManagement = Objects.requireNonNull(clientManagement, "clientManagement");
    }

    @Override
    public boolean isAssigned(UUID agentId, UUID clientId) {
        // The CRM can only answer for the owner of the forwarded token. If that is not the Agent
        // being asked about, the answer would be about someone else - deny rather than guess.
        boolean callerIsAgent = CallerBearerTokenInterceptor.caller()
                .map(JwtAuthenticationToken::getName)
                .filter(agentId.toString()::equals)
                .isPresent();
        if (!callerIsAgent) {
            return false;
        }

        try {
            clientManagement.get().uri("/api/v1/clients/{clientId}", clientId).retrieve().toBodilessEntity();
            return true;
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            // 404: not this Agent's client (or no such client). 401/403: the session or role is no
            // longer valid for the CRM. All three are a clear "no".
            if (status == 401 || status == 403 || status == 404) {
                return false;
            }
            throw new CrmUnavailableException("client-management answered " + status + " to an assignment check", e);
        } catch (RestClientException e) {
            throw new CrmUnavailableException("client-management could not be reached for an assignment check", e);
        }
    }
}
