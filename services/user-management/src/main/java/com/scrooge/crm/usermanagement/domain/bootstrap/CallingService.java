package com.scrooge.crm.usermanagement.domain.bootstrap;


/**
 * The CRM services permitted to call User Management's internal APIs.
 *
 * <p>Each has its own confidential Cognito machine app client, never shared, and the service
 * identity is derived server-side from that client's ID. A service name or client ID asserted
 * in a request body is never accepted in its place.
 */
public enum CallingService {
    CLIENT_SERVICE,
    ACCOUNT_SERVICE,
    TRANSACTION_SERVICE,
    OUTREACH_SERVICE,
    /** Smart Case Desk; asks only whether a signed-in staff member may act. */
    CASE_SERVICE,
    /** The Ask the Lake agent; asks only whether a signed-in staff member may act. */
    LAKE_AGENT
}
