package com.scrooge.crm.engagementoutreach.domain.access;

import java.util.Objects;

/** The answer to one authorization check: the caller, or the reason they were refused. */
public sealed interface AuthorizationDecision {

    record Granted(CallerIdentity caller) implements AuthorizationDecision {
        public Granted {
            Objects.requireNonNull(caller, "caller");
        }
    }

    record Denied(DenialReason reason) implements AuthorizationDecision {
        public Denied {
            Objects.requireNonNull(reason, "reason");
        }
    }
}
