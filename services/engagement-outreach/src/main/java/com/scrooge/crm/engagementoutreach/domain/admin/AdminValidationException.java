package com.scrooge.crm.engagementoutreach.domain.admin;

import com.scrooge.crm.engagementoutreach.domain.attempt.FieldViolation;
import java.util.List;

/** An admin request that is well-formed but not acceptable: 422 with the fields. */
public class AdminValidationException extends RuntimeException {

    private final List<FieldViolation> violations;

    public AdminValidationException(List<FieldViolation> violations) {
        super("Invalid admin request: " + violations);
        this.violations = List.copyOf(violations);
    }

    public AdminValidationException(String field, String message) {
        this(List.of(new FieldViolation(field, message)));
    }

    public List<FieldViolation> violations() {
        return violations;
    }
}
