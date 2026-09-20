package com.scrooge.crm.usermanagement.infrastructure.cognito;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/** Measures Cognito SDK calls separately from service-owned request work. */
@Component
class CognitoMetrics {

    static final String METRIC_NAME = "crm.cognito.operation";

    private final MeterRegistry meters;

    CognitoMetrics(MeterRegistry meters) {
        this.meters = meters;
    }

    <T> T record(String operation, Supplier<T> call) {
        Timer.Sample sample = Timer.start(meters);
        try {
            T result = call.get();
            sample.stop(timer(operation, "success"));
            return result;
        } catch (RuntimeException failure) {
            sample.stop(timer(operation, "failure"));
            throw failure;
        }
    }

    private Timer timer(String operation, String outcome) {
        return Timer.builder(METRIC_NAME)
                .tag("operation", operation)
                .tag("outcome", outcome)
                .publishPercentileHistogram()
                .register(meters);
    }
}
