package com.scrooge.crm.engagementoutreach.infrastructure.demo;

import com.scrooge.crm.engagementoutreach.domain.access.AuthorizationDecision;
import com.scrooge.crm.engagementoutreach.domain.access.AuthorizationPort;
import com.scrooge.crm.engagementoutreach.domain.access.AuthorizationRequest;
import com.scrooge.crm.engagementoutreach.domain.access.CallerIdentity;
import com.scrooge.crm.engagementoutreach.domain.access.DenialReason;
import com.scrooge.crm.engagementoutreach.domain.access.Role;
import com.scrooge.crm.engagementoutreach.infrastructure.config.DemoProperties.RosterEntry;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Stands in for User Management in demo mode: a token subject on the roster gets its role, and
 * anyone else is denied. The token itself has already been validated in full.
 */
public final class DemoAuthorizationAdapter implements AuthorizationPort {

    private final Map<String, Role> rolesBySubject;

    public DemoAuthorizationAdapter(List<RosterEntry> roster) {
        this.rolesBySubject = roster.stream().collect(Collectors.toUnmodifiableMap(RosterEntry::subject, RosterEntry::role));
    }

    @Override
    public AuthorizationDecision authorize(AuthorizationRequest request) {
        Role role = rolesBySubject.get(request.subject());
        return role == null
                ? new AuthorizationDecision.Denied(DenialReason.ACCOUNT_UNKNOWN)
                : new AuthorizationDecision.Granted(new CallerIdentity(request.subject(), role));
    }
}
