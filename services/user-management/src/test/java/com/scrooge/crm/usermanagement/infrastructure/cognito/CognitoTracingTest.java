package com.scrooge.crm.usermanagement.infrastructure.cognito;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CognitoTracingTest {

    private final Tracer tracer = mock(Tracer.class);
    private final Span.Builder spanBuilder = mock(Span.Builder.class);
    private final Span span = mock(Span.class);
    private final Tracer.SpanInScope scope = mock(Tracer.SpanInScope.class);
    private final CognitoTracing tracing = new CognitoTracing(tracer);

    @BeforeEach
    void configureSpan() {
        when(tracer.spanBuilder()).thenReturn(spanBuilder);
        when(spanBuilder.name("CognitoIdentityProvider.AdminDisableUser")).thenReturn(spanBuilder);
        when(spanBuilder.kind(Span.Kind.CLIENT)).thenReturn(spanBuilder);
        when(spanBuilder.tag("rpc.system", "aws-api")).thenReturn(spanBuilder);
        when(spanBuilder.start()).thenReturn(span);
        when(tracer.withSpan(span)).thenReturn(scope);
    }

    @Test
    void createsASafeClientSpanForSuccessfulCalls() {
        assertThat(tracing.record("AdminDisableUser", () -> "done")).isEqualTo("done");

        verify(spanBuilder).name("CognitoIdentityProvider.AdminDisableUser");
        verify(spanBuilder).kind(Span.Kind.CLIENT);
        verify(spanBuilder).tag("rpc.system", "aws-api");
        verify(span).tag("outcome", "success");
        verify(span).end();
    }

    @Test
    void recordsAndRethrowsFailuresWithoutAddingRequestData() {
        IllegalStateException failure = new IllegalStateException("provider response");

        assertThatThrownBy(() -> tracing.record("AdminDisableUser", () -> {
            throw failure;
        })).isSameAs(failure);

        verify(span).tag("outcome", "failure");
        verify(span).error(failure);
        verify(span).end();
    }
}
