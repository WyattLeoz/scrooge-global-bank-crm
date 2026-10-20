package com.scrooge.crm.meetingcopilot.domain.access;

import java.util.Set;

/** Trusted administrator read scope, established from a live User Management decision. */
public interface StaffReadScope {
    StaffReadScope NONE = new StaffReadScope() {};
    default boolean isAdministrator() { return false; }
    default Set<String> clientIds() { return Set.of(); }
    default boolean canReadClient(String clientId) { return false; }
}
