package com.scrooge.crm.usermanagement.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;

/**
 * A consuming service asking whether one session may act.
 *
 * <p>Carries identifiers only. The caller has already verified the access token's
 * signature, issuer, expiry, {@code token_use} and {@code client_id}, and extracted
 * the token subject, refresh-family identifier and original authentication time.
 * Bearer tokens are deliberately never forwarded between services: that keeps
 * end-user credentials off internal hops and stops malformed or expired tokens
 * from reaching this fan-in at all.
 *
 * @param subject            Cognito subject from the validated access token
 * @param originJti          Cognito refresh-token family identifier
 * @param authTime           original authentication time from the access token
 * @param activityEligible   whether the endpoint the caller is serving is
 *                           classified as able to count as user activity. Server
 *                           classification lives with each service; this service
 *                           validates it against the request rather than trusting
 *                           the header alone.
 * @param userInitiated      whether the end user initiated the request, as
 *                           signalled by the frontend. Necessary but not
 *                           sufficient to advance the inactivity deadline.
 */
public record AuthorizationCheckRequest(
        @NotBlank String subject,
        @NotBlank String originJti,
        @NotNull Instant authTime,
        boolean activityEligible,
        boolean userInitiated) {
}
