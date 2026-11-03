package com.scrooge.crm.clientrequest.domain;

/**
 * A dependency the request cannot go without (Client Management deciding what an Admin may see, or the
 * model on a path with no non-AI answer) did not answer or is not being called after repeated failures.
 * The request ends as 503; nothing is allowed or made up in its place.
 */
public class DependencyUnavailableException extends RuntimeException {

    public DependencyUnavailableException(String detail, Throwable cause) {
        super(detail, cause);
    }
}
