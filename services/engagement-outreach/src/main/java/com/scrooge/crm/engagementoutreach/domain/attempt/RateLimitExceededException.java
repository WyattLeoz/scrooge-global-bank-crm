package com.scrooge.crm.engagementoutreach.domain.attempt;

/** Too many attempts logged by one agent in the last minute (spec §21.2 A06): 429. */
public class RateLimitExceededException extends RuntimeException {

    public RateLimitExceededException(int limit) {
        super("More than " + limit + " attempts logged in a minute");
    }
}
