package com.scrooge.crm.engagementoutreach.domain.attempt;

/** One invalid field in a log request, reported with a 422. */
public record FieldViolation(String field, String message) {
}
