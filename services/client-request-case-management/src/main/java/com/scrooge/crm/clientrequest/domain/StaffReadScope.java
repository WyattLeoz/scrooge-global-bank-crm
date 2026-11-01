package com.scrooge.crm.clientrequest.domain;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Trusted administrator read scope, established from a live User Management decision. */
public interface StaffReadScope {
    StaffReadScope NONE = new StaffReadScope() {};
    default boolean isAdministrator() { return false; }
    /** Whether the caller is an Admin or Root Admin by the same live check, whatever the request's method. */
    default boolean isAdministratorCaller() { return false; }
    default Set<String> clientIds() { return Set.of(); }
    default boolean canReadClient(String clientId) { return false; }
    /** The caller's User Management id, from the same live check; empty without one (local header sign-in). */
    default Optional<UUID> userId() { return Optional.empty(); }
}
