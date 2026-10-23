package com.scrooge.crm.engagementoutreach.domain.attempt;

import com.scrooge.crm.engagementoutreach.domain.rules.RuleViolation;
import java.util.List;

/** The contact must never be recorded as outbound (closed or inactive client): 422, cannot be acknowledged (ADR 0005). */
public class ContactHardBlockException extends RuntimeException {

    private final List<RuleViolation> violations;

    public ContactHardBlockException(List<RuleViolation> violations) {
        super("Hard contact rule: " + violations.stream().map(v -> v.code().name()).toList());
        this.violations = List.copyOf(violations);
    }

    public List<RuleViolation> violations() {
        return violations;
    }
}
