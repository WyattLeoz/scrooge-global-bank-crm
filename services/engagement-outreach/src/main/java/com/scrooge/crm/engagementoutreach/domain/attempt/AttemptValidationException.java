package com.scrooge.crm.engagementoutreach.domain.attempt;

import java.util.List;

/** The log request is well-formed but not acceptable (spec §9 validation): 422 with the fields. */
public class AttemptValidationException extends RuntimeException {

    private final List<FieldViolation> violations;

    public AttemptValidationException(List<FieldViolation> violations) {
        super("Invalid attempt: " + violations);
        this.violations = List.copyOf(violations);
    }

    public List<FieldViolation> violations() {
        return violations;
    }
}
