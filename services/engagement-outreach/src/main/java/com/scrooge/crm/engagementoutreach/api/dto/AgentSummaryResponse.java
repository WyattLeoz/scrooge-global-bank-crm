package com.scrooge.crm.engagementoutreach.api.dto;

import com.scrooge.crm.engagementoutreach.domain.queue.QueueService.Totals;

/** {@code GET /me/summary}: the counts on the Agent's home page. */
public record AgentSummaryResponse(Totals totals) {
}
