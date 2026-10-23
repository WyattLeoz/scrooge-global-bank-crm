package com.scrooge.crm.clientmanagement.infrastructure.outreach;

import com.scrooge.crm.clientmanagement.domain.outreach.OutreachSnapshotStore;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Bounded hourly cleanup affects payloads only; permanent receipts have no cleanup path. */
@Component
public class OutreachSnapshotCleanup {
    private final OutreachSnapshotStore store;
    public OutreachSnapshotCleanup(OutreachSnapshotStore store) { this.store = store; }
    @Scheduled(cron = "15 0 * * * *", zone = "UTC")
    public void clean() { store.cleanExpiredPayloads(); }
}
