package com.scrooge.crm.usermanagement.domain.user;

import com.scrooge.crm.usermanagement.domain.*;

import java.util.Objects;

/**
 * What an administrator supplies to invite a user: names, login email and an assignable role.
 *
 * <p>The email is trimmed here so the address the audit record, the entity and the provider see is
 * one value. Root is refused: it is created only by the bootstrap maintenance command, never through
 * the API.
 */
public record NewUser(UserName name, String email, Role role) {

    public NewUser {
        Objects.requireNonNull(name, "name must not be null");
        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException("email must not be blank");
        }
        email = email.trim();
        Objects.requireNonNull(role, "role must not be null");
        if (!role.isAssignable()) {
            throw new IllegalArgumentException("role is not assignable through the API: " + role);
        }
    }
}
