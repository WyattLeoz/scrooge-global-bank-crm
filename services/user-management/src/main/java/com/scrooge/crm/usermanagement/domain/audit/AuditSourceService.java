package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.domain.bootstrap.CallingService;

/** The service that originally committed the audited business event. */
public enum AuditSourceService {
    USER_MANAGEMENT,
    CLIENT_MANAGEMENT,
    ACCOUNT_MANAGEMENT,
    CLIENT_REQUEST_CASE_MANAGEMENT,
    ENGAGEMENT_OUTREACH;

    public static AuditSourceService from(CallingService caller) {
        return switch (caller) {
            case OUTREACH_SERVICE -> ENGAGEMENT_OUTREACH;
            case CLIENT_SERVICE -> CLIENT_MANAGEMENT;
            case ACCOUNT_SERVICE -> ACCOUNT_MANAGEMENT;
            // Case Desk audits through EventBridge, and the lake agent writes no audit.
            case TRANSACTION_SERVICE, CASE_SERVICE, LAKE_AGENT -> throw new ProblemException(Problem.FORBIDDEN);
        };
    }
}
