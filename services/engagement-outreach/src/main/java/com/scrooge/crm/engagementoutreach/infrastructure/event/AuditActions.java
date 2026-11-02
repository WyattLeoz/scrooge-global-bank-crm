package com.scrooge.crm.engagementoutreach.infrastructure.event;

import tools.jackson.databind.JsonNode;

/**
 * The shared audit action for a stored event type. Reads the stored name rather than
 * {@code EventType}, so events earlier releases wrote (state changes, closures and reopenings by
 * an admin, campaign and workflow changes) still deliver while they drain.
 */
public final class AuditActions {

    private AuditActions() {
    }

    public static String of(String eventType, JsonNode payload) {
        return switch (eventType) {
            case "ATTEMPT_LOGGED" -> "OUTREACH_ATTEMPT_LOGGED";
            case "CONTACT_RULE_OVERRIDDEN" -> "CONTACT_RULE_OVERRIDDEN";
            case "CLIENT_OUTREACH_CLOSED" -> "CLIENT_OUTREACH_CLOSED";
            case "ENGAGEMENT_STATE_CHANGED" -> "ENGAGEMENT_STATE_CHANGED";
            case "CLIENT_OUTREACH_REOPENED" -> "CLIENT_OUTREACH_REOPENED";
            case "WORKFLOW_CHANGED" -> "OUTREACH_WORKFLOW_CHANGED";
            case "WORKFLOW_RUN_CHANGED" -> "OUTREACH_WORKFLOW_RUN_CHANGED";
            case "CAMPAIGN_CHANGED" -> switch (payload.path("change").asString("")) {
                case "CREATED" -> "CAMPAIGN_CREATED";
                case "STATUS_CHANGED" -> "CAMPAIGN_STATUS_CHANGED";
                default -> "CAMPAIGN_UPDATED";
            };
            default -> throw new IllegalArgumentException("No audit action for event type " + eventType);
        };
    }
}
