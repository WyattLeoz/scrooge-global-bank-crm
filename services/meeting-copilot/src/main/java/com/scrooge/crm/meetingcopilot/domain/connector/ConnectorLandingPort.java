package com.scrooge.crm.meetingcopilot.domain.connector;

import java.net.URI;

/**
 * Where the Agent's browser is sent once a handshake ends. A port so the API layer needs no knowledge of the
 * frontend's address (it is deployment configuration), and so the destination can be asserted in tests.
 *
 * <p>The URIs never carry a code, a state, a token, or <em>why</em> a check failed: only that it did, and for
 * which provider family, plus - once the handshake is proven genuine - that a permission was withheld.
 */
public interface ConnectorLandingPort {

    URI connected(ConnectorProvider provider);

    URI failed(ConnectorProvider.Family family, ConnectorConnectionService.Failure failure);
}
