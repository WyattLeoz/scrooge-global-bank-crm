package com.scrooge.crm.clientrequest.domain;

import static com.scrooge.crm.clientrequest.domain.CaseStatus.APPROVED;
import static com.scrooge.crm.clientrequest.domain.CaseStatus.COMPLETED;
import static com.scrooge.crm.clientrequest.domain.CaseStatus.ESCALATED;
import static com.scrooge.crm.clientrequest.domain.CaseStatus.IN_REVIEW;
import static com.scrooge.crm.clientrequest.domain.CaseStatus.NEEDS_INFORMATION;
import static com.scrooge.crm.clientrequest.domain.CaseStatus.NEW;
import static com.scrooge.crm.clientrequest.domain.CaseStatus.REJECTED;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/** Which status moves are legal. Pure: no Spring, no I/O, no clock. */
public final class CaseTransitionPolicy {

    private static final Map<CaseStatus, Set<CaseStatus>> ALLOWED = new EnumMap<>(CaseStatus.class);

    static {
        ALLOWED.put(NEW, EnumSet.of(IN_REVIEW, ESCALATED, REJECTED));
        ALLOWED.put(IN_REVIEW, EnumSet.of(NEEDS_INFORMATION, ESCALATED, APPROVED, REJECTED));
        ALLOWED.put(NEEDS_INFORMATION, EnumSet.of(IN_REVIEW, REJECTED));
        ALLOWED.put(ESCALATED, EnumSet.of(IN_REVIEW, APPROVED, REJECTED));
        // Completed only follows an approved action. For a personal-details change that action is the profile update done by
        // ClientProfileUpdateService; other categories' actions are still simulated for the MVP.
        ALLOWED.put(APPROVED, EnumSet.of(COMPLETED));
        ALLOWED.put(REJECTED, EnumSet.noneOf(CaseStatus.class));
        ALLOWED.put(COMPLETED, EnumSet.noneOf(CaseStatus.class));
    }

    public boolean permits(CaseStatus from, CaseStatus to) {
        return ALLOWED.get(from).contains(to);
    }

    public Set<CaseStatus> nextStatuses(CaseStatus from) {
        return EnumSet.copyOf(ALLOWED.get(from));
    }

    /** A decision the client or a reviewer may question must carry a written reason. */
    public boolean requiresReason(CaseStatus to) {
        return to == ESCALATED || to == REJECTED || to == NEEDS_INFORMATION;
    }
}