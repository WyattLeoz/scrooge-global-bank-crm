package com.scrooge.crm.usermanagement.domain.bootstrap;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.user.*;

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
    TRANSACTION_SERVICE
}
