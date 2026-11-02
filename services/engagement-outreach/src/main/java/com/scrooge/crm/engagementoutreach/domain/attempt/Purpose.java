package com.scrooge.crm.engagementoutreach.domain.attempt;

/**
 * Why the contact happened. CAMPAIGN appears on attempts earlier releases recorded for a campaign;
 * campaigns are gone, so a new attempt is RELATIONSHIP or SERVICE.
 */
public enum Purpose {
    CAMPAIGN, RELATIONSHIP, SERVICE
}
