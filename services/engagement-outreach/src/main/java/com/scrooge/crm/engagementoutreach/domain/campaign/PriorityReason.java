package com.scrooge.crm.engagementoutreach.domain.campaign;

/** One scoring factor shown to the agent, such as {@code PRIOR_CONVERSION, "Converted in ...", 15}. */
public record PriorityReason(String code, String text, int points) {
}
