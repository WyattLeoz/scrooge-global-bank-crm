package com.scrooge.crm.engagementoutreach.domain.attempt;

import com.scrooge.crm.engagementoutreach.domain.rules.RuleViolation;
import java.util.List;

/**
 * The contact breaks soft rules the agent has not acknowledged: 409 with every violation, so
 * the agent can resend with {@code acknowledgedViolations} (ADR 0005).
 */
public class ContactRuleViolationException extends RuntimeException {

    private final List<RuleViolation> violations;

    public ContactRuleViolationException(List<RuleViolation> violations) {
        super("Unacknowledged contact rules: " + violations.stream().map(v -> v.code().name()).toList());
        this.violations = List.copyOf(violations);
    }

    public List<RuleViolation> violations() {
        return violations;
    }
}
