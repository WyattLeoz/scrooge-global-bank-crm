package com.scrooge.crm.usermanagement.infrastructure.cognito;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/** Creates provider-neutral Cognito dependency spans without exposing request data. */
@Component
class CognitoTracing {

    private static final String SPAN_PREFIX = "CognitoIdentityProvider.";

    private final Tracer tracer;

    CognitoTracing(Tracer tracer) {
        this.tracer = tracer;
    }

    <T> T record(String operation, Supplier<T> call) {
        Span span = tracer.spanBuilder()
                .name(SPAN_PREFIX + operation)
                .kind(Span.Kind.CLIENT)
                .tag("rpc.system", "aws-api")
                .start();
        try (Tracer.SpanInScope ignored = tracer.withSpan(span)) {
            T result = call.get();
            span.tag("outcome", "success");
            return result;
        } catch (RuntimeException failure) {
            span.tag("outcome", "failure");
            span.error(failure);
            throw failure;
        } finally {
            span.end();
        }
    }
}
