package com.scrooge.crm.meetingcopilot.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where the transaction service lives and the service credential the copilot reads it with
 * ({@code crm.copilot.transactions.*}). Unlike client-management and account-management, which are
 * called with the Agent's own token, the transaction service accepts only a machine token
 * (client-credentials), so this module needs a credential of its own.
 *
 * <p>All-or-nothing: leaving every value blank switches the source off (it is not offered to the model
 * and is reported as not connected); setting some but not all is a configuration mistake and refuses to
 * start, rather than silently running without transactions.
 */
@ConfigurationProperties("crm.copilot.transactions")
public record TransactionProperties(String baseUrl, String tokenUri, String clientId, String clientSecret, String scope) {

    public TransactionProperties {
        boolean any = notBlank(baseUrl) || notBlank(tokenUri) || notBlank(clientId) || notBlank(clientSecret) || notBlank(scope);
        boolean all = notBlank(baseUrl) && notBlank(tokenUri) && notBlank(clientId) && notBlank(clientSecret) && notBlank(scope);
        if (any && !all) {
            throw new IllegalStateException("crm.copilot.transactions.* is partly set: base-url, token-uri, client-id, "
                    + "client-secret and scope are all required (or leave all five blank to disable transactions)");
        }
        if (all) {
            UrlPolicy.requireHttpsUnlessLoopback(baseUrl, "crm.copilot.transactions.base-url");
            UrlPolicy.requireHttpsUnlessLoopback(tokenUri, "crm.copilot.transactions.token-uri");
        }
    }

    public boolean isConfigured() {
        return notBlank(baseUrl) && notBlank(tokenUri) && notBlank(clientId) && notBlank(clientSecret) && notBlank(scope);
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    /** A record prints every component; this one must never print the secret. */
    @Override
    public String toString() {
        return "TransactionProperties[baseUrl=" + baseUrl + ", tokenUri=" + tokenUri + ", clientId=" + clientId
                + ", clientSecret=<redacted>, scope=" + scope + "]";
    }
}
