package com.scrooge.crm.engagementoutreach.domain.scope;

/** Trusted deployment configuration, never browser input or an inferred currency/token value. */
public interface OutreachEntity {
    String entity();
    boolean integrated();
}
