package com.scrooge.crm.usermanagement.domain.identity;

import com.scrooge.crm.usermanagement.domain.*;

/**
 * What the identity provider currently holds for one user, as far as onboarding needs to know.
 *
 * @param subject the provider's stable subject
 * @param enabled whether the provider permits sign-in
 * @param passwordChangeRequired whether the user still holds only the temporary credential
 * @param totpActive whether an authenticator-app (TOTP) factor is verified and active
 */
public record IdentityProfile(String subject, boolean enabled, boolean passwordChangeRequired, boolean totpActive) {
}
