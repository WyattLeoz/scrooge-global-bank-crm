package com.scrooge.crm.engagementoutreach.domain.access;

import java.util.UUID;

/**
 * Whether the caller may record outreach for a client right now (spec §11.2). Demo mode answers
 * from the snapshot's owner; integrated mode asks Client Management ({@code RECORD_OUTREACH}) on
 * every write. Fails closed: when the answer can't be had, it throws
 * {@link ClientAccessUnavailableException}, never "allowed".
 */
public interface ClientAccessPort {

    boolean mayRecordOutreach(String callerId, UUID clientId);
}
