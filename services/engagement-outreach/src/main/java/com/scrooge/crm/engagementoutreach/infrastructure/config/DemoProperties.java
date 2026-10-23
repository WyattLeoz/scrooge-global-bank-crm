package com.scrooge.crm.engagementoutreach.infrastructure.config;

import com.scrooge.crm.engagementoutreach.domain.access.Role;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code crm.outreach.demo}: the users demo mode recognises, in place of User Management. Only
 * read when {@code crm.outreach.mode=demo}.
 */
@ConfigurationProperties("crm.outreach.demo")
public record DemoProperties(
        @DefaultValue List<RosterEntry> roster,
        /** Load {@code seed/outreach-demo.json} when the application is ready. Demo mode only. */
        @DefaultValue("false") boolean seedOnStartup) {

    public DemoProperties {
        roster = List.copyOf(roster);
    }

    /** A token subject and the role it gets. In demo mode the CRM user id is the subject. */
    public record RosterEntry(String subject, Role role) {
    }
}
