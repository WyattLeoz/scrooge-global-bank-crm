package com.scrooge.crm.engagementoutreach.domain.access;

/**
 * Decides whether the token's user may use the CRM right now, and who they are.
 *
 * <p>Implementations must answer from a fresh check every time and must never cache a
 * {@link AuthorizationDecision.Granted}. When the answer cannot be obtained they throw
 * {@link AuthorizationUnavailableException}; they never fall back to granting (ADR 0001).
 */
public interface AuthorizationPort {

    AuthorizationDecision authorize(AuthorizationRequest request);
}
