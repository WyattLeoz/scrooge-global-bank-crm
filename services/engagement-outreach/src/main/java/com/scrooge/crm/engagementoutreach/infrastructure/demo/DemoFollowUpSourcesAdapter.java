package com.scrooge.crm.engagementoutreach.infrastructure.demo;

import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpSourcesPort;
import java.time.LocalDate;

/**
 * Demo mode has no Client Management or Smart Case Desk, so the Follow-ups board names all three sources as unavailable
 * and shows only this service's own callbacks.
 */
public final class DemoFollowUpSourcesAdapter implements FollowUpSourcesPort {

    @Override
    public Sources read(LocalDate from, LocalDate to) {
        return new Sources(null, null, null);
    }
}
