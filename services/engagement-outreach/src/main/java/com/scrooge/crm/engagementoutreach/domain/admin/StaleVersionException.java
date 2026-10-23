package com.scrooge.crm.engagementoutreach.domain.admin;

/** The edit was based on an older version of the campaign: 409, reload and try again. */
public class StaleVersionException extends RuntimeException {

    public StaleVersionException(long expected, long actual) {
        super("Campaign is at version " + actual + ", not " + expected);
    }
}
