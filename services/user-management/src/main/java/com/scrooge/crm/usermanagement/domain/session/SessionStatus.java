package com.scrooge.crm.usermanagement.domain.session;


/**
 * Stored state of a CRM session.
 *
 * <p>Note this is only the persisted flag. A session that is {@code ACTIVE} here
 * may still be invalid because a deadline has passed; validity is decided by
 * {@link SessionPolicy}, never by this field alone. Expiry is not written back
 * eagerly, so an expired session stays {@code ACTIVE} in the row until something
 * terminates it.
 */
public enum SessionStatus {
    ACTIVE,
    TERMINATED
}
