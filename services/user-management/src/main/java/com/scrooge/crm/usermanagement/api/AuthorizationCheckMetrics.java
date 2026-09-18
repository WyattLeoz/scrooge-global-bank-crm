package com.scrooge.crm.usermanagement.api;

import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.function.Supplier;

/** Records the service-owned portion of an internal authorization check. */
class AuthorizationCheckMetrics {

    static final String METRIC_NAME = "crm.authorization.check";

    private final MeterRegistry meters;

    AuthorizationCheckMetrics(MeterRegistry meters) {
        this.meters = meters;
    }

    AuthorizationDecision record(SessionActivity activity, Supplier<AuthorizationDecision> check) {
        String activityType = activity.endpointEligible() && activity.userInitiated() ? "qualifying-write" : "read";
        Timer.Sample sample = Timer.start(meters);
        try {
            AuthorizationDecision decision = check.get();
            sample.stop(timer(activityType, decision.granted() ? "allow" : "deny"));
            return decision;
        } catch (RuntimeException failure) {
            sample.stop(timer(activityType, "error"));
            throw failure;
        }
    }

    private Timer timer(String activity, String outcome) {
        return Timer.builder(METRIC_NAME)
                .tag("activity", activity)
                .tag("outcome", outcome)
                .publishPercentileHistogram()
                .register(meters);
    }
}
