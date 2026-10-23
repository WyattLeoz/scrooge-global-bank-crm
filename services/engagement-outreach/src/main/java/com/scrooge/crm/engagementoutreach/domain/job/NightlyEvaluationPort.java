package com.scrooge.crm.engagementoutreach.domain.job;

import java.util.Optional;

/** Runs the nightly evaluation on request, for demos and tests (spec §15). */
public interface NightlyEvaluationPort {

    /** Runs now, whether or not it already ran today. Empty where on-demand runs are not allowed (outside demo mode). */
    Optional<JobRunResult> runOnDemand();
}
