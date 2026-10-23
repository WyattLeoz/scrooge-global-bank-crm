package com.scrooge.crm.engagementoutreach.domain.attempt;

/** Result of a contact attempt. Only NO_ANSWER means the client was not reached. */
public enum Outcome {
    CONNECTED, NO_ANSWER, CALLBACK_REQUESTED, NOT_INTERESTED, INTERESTED, CONVERTED, DO_NOT_CONTACT;

    /** The client was actually spoken to (spec §4). Every outcome except NO_ANSWER. */
    public boolean isReached() {
        return this != NO_ANSWER;
    }
}
