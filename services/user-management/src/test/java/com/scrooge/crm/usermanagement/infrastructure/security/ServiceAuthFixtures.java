package com.scrooge.crm.usermanagement.infrastructure.security;

import com.scrooge.crm.usermanagement.domain.bootstrap.CallingService;
import java.net.URI;
import java.util.Map;

/** Synthetic Cognito settings for security unit tests. No value here identifies a real pool or client. */
final class ServiceAuthFixtures {

    static final String ISSUER = "https://cognito-idp.ap-southeast-1.amazonaws.com/ap-southeast-1_TestPool";
    static final String HUMAN_CLIENT = "human-web-client";
    static final String CLIENT_SERVICE_CLIENT = "client-service-machine";
    static final String ACCOUNT_SERVICE_CLIENT = "account-service-machine";
    static final String TRANSACTION_SERVICE_CLIENT = "transaction-service-machine";
    static final String INTERNAL_SCOPE = "user-management/authorization.check";

    private ServiceAuthFixtures() {
    }

    static Map<CallingService, String> machineClients() {
        return Map.of(
                CallingService.CLIENT_SERVICE, CLIENT_SERVICE_CLIENT,
                CallingService.ACCOUNT_SERVICE, ACCOUNT_SERVICE_CLIENT,
                CallingService.TRANSACTION_SERVICE, TRANSACTION_SERVICE_CLIENT);
    }

    static ServiceAuthProperties properties() {
        return new ServiceAuthProperties(URI.create(ISSUER), HUMAN_CLIENT, INTERNAL_SCOPE, machineClients());
    }
}
