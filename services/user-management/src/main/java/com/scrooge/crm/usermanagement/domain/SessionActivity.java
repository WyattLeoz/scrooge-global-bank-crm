package com.scrooge.crm.usermanagement.domain;

/** Server and caller signals used to decide whether a request counts as activity. */
public record SessionActivity(boolean endpointEligible, boolean userInitiated) {
}
