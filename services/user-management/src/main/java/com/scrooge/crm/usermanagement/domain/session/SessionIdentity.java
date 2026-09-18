package com.scrooge.crm.usermanagement.domain.session;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.authorization.*;

import java.time.Instant;
import java.util.Objects;

/** Immutable identity of one Cognito refresh-token family. */
public record SessionIdentity(String subject, String originJti, Instant authenticatedAt) {

    public SessionIdentity {
        subject = requireNonBlank(subject, "subject");
        originJti = requireNonBlank(originJti, "originJti");
        Objects.requireNonNull(authenticatedAt, "authenticatedAt");
    }

    private static String requireNonBlank(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
