package com.scrooge.crm.usermanagement.api.dto;

import com.scrooge.crm.usermanagement.domain.user.UserName;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * The editable-field allowlist for a name edit: these two fields and nothing else.
 *
 * <p>A body carrying any other property - role, email, status, id - is refused as unreadable,
 * because the service fails on unknown JSON properties rather than ignoring them.
 */
public record UpdateUserNameRequest(
        @NotBlank @Size(max = UserName.MAX_LENGTH) String firstName,
        @NotBlank @Size(max = UserName.MAX_LENGTH) String lastName) {

    public UserName toUserName() {
        return new UserName(firstName, lastName);
    }
}
