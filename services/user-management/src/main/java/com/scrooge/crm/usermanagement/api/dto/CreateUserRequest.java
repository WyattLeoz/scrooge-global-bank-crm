package com.scrooge.crm.usermanagement.api.dto;

import com.scrooge.crm.usermanagement.domain.user.NewUser;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.user.UserName;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * The editable-field allowlist for inviting a user: names, login email and role, nothing else.
 *
 * <p>The email is trimmed before validation, as the reservation policy requires, so the address
 * validated is the one stored and compared. Root is refused here because the contract admits only
 * {@code ADMIN} and {@code AGENT}; the permission policy refuses it again behind this.
 */
public record CreateUserRequest(
        @NotBlank @Size(max = UserName.MAX_LENGTH) String firstName,
        @NotBlank @Size(max = UserName.MAX_LENGTH) String lastName,
        @NotBlank @Email @Size(max = CreateUserRequest.MAX_EMAIL_LENGTH) String email,
        @NotNull Role role) {

    /** Matches the {@code crm_user.email} column width. */
    public static final int MAX_EMAIL_LENGTH = 255;

    public CreateUserRequest {
        email = email == null ? null : email.trim();
    }

    @AssertTrue(message = "must be ADMIN or AGENT")
    public boolean isRoleAssignable() {
        return role == null || role.isAssignable();
    }

    public NewUser toNewUser() {
        return new NewUser(new UserName(firstName, lastName), email, role);
    }
}
