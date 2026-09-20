package com.scrooge.crm.usermanagement.api.dto;

import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import java.util.List;
import org.springframework.data.domain.Page;

/** One page of the user directory. Never a bare array, so the envelope can grow. */
public record UserPage(List<UserResponse> items, int page, int size, long totalItems) {

    public static UserPage from(Page<CrmUser> users) {
        return new UserPage(
                users.getContent().stream().map(UserResponse::from).toList(),
                users.getNumber(),
                users.getSize(),
                users.getTotalElements());
    }
}
