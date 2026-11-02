package com.scrooge.crm.engagementoutreach.api.dto;

import com.scrooge.crm.engagementoutreach.domain.queue.QueueItem;
import java.util.List;

/** {@code GET /queue}: the caller's callbacks, soonest first, at most {@code limit} items. */
public record QueueResponse(List<QueueItem> items) {
}
