package com.scrooge.crm.engagementoutreach.api;

import com.scrooge.crm.engagementoutreach.domain.job.JobRunResult;
import com.scrooge.crm.engagementoutreach.domain.job.NightlyEvaluationPort;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Runs the nightly evaluation on demand, so a demo can show ageing without waiting for 02:00.
 * ADMIN only, and demo mode only (404 otherwise). Under {@code /api} rather than
 * {@code /internal} so it goes through the same token, scope and caller checks as every other
 * admin action.
 */
@RestController
class AdminJobController {

    private final NightlyEvaluationPort nightly;

    AdminJobController(NightlyEvaluationPort nightly) {
        this.nightly = nightly;
    }

    @PostMapping("/api/v1/outreach/admin/jobs/nightly-evaluation/run")
    ResponseEntity<JobRunResult> runNightlyEvaluation(CallingUser caller) {
        caller.requireAdmin();
        return nightly.runOnDemand()
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
