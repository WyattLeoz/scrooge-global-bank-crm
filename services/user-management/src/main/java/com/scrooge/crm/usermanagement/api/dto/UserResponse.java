package com.scrooge.crm.usermanagement.api.dto;

import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.Role;
import java.time.Instant;
import java.util.UUID;

/**
 * One CRM user as every authorised reader sees it.
 *
 * <p>The same shape for every role: a reader's role filters which users they get, never which
 * fields. Deliberately omits the Cognito subject, the normalised email, credential-transition
 * state, deletion time and the optimistic-lock version.
 *
 * @param onboardingCompletedAt null while the invitation is pending
 */
public record UserResponse(
        UUID id,
        String firstName,
        String lastName,
        String email,
        Role role,
        AccountStatus status,
        Instant createdAt,
        Instant onboardingCompletedAt) {

    public static UserResponse from(CrmUser user) {
        return new UserResponse(
                user.id(),
                user.firstName(),
                user.lastName(),
                user.email(),
                user.role(),
                user.status(),
                user.createdAt(),
                user.onboardingCompletedAt());
    }
}
