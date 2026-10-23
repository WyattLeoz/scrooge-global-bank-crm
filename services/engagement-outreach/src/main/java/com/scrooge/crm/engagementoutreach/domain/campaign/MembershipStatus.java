package com.scrooge.crm.engagementoutreach.domain.campaign;

/** Where a client stands in one campaign (spec §4). */
public enum MembershipStatus {
    ELIGIBLE, CALLBACK_HELD, LIMITED, CAPPED, CONVERTED, DECLINED, SUPPRESSED, INELIGIBLE, CONTROL
}
