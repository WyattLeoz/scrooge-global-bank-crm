package com.scrooge.crm.engagementoutreach.api;

import com.scrooge.crm.engagementoutreach.api.dto.AgentSummaryResponse;
import com.scrooge.crm.engagementoutreach.api.dto.QueueResponse;
import com.scrooge.crm.engagementoutreach.domain.queue.QueueService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The Agent's queue of callbacks and the counts on their home page. AGENT only. */
@RestController
@RequestMapping("/api/v1/outreach")
class QueueController {

    private final QueueService queues;

    QueueController(QueueService queues) {
        this.queues = queues;
    }

    /** The caller's OPEN callbacks due before {@code until} (default: the end of today, SGT), overdue included. */
    @GetMapping("/queue")
    ResponseEntity<QueueResponse> queue(
            CallingUser caller,
            @RequestParam(required = false) Instant until,
            @RequestParam(defaultValue = "" + QueueService.DEFAULT_LIMIT) @Min(1) @Max(QueueService.MAX_LIMIT) int limit) {
        caller.requireAgent();
        return noStore(new QueueResponse(queues.queue(caller.userId(), until, limit)));
    }

    @GetMapping("/me/summary")
    ResponseEntity<AgentSummaryResponse> summary(CallingUser caller) {
        caller.requireAgent();
        return noStore(new AgentSummaryResponse(queues.totals(caller.userId())));
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
