package com.scrooge.crm.clientmanagement.domain.outreach;

import java.util.UUID;

public interface OutreachSnapshotStore {
    OutreachSnapshot.Created capture(String entity, String caller, UUID key);
    OutreachSnapshot.Manifest manifest(String entity, String caller, UUID snapshotId);
    OutreachSnapshot.Page page(String entity, String caller, UUID snapshotId, UUID cursor, int size);
    /** Bounded payload-only cleanup. Permanent receipts are never deleted. */
    int cleanExpiredPayloads();
}
