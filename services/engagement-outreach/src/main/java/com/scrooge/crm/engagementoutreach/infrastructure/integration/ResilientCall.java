package com.scrooge.crm.engagementoutreach.infrastructure.integration;

import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.util.function.Supplier;

/**
 * A call guarded by a bulkhead and a circuit breaker. An open breaker or a full bulkhead fails at
 * once, without touching the network, as a {@link DependencyFailure}.
 */
public final class ResilientCall {

    private final CircuitBreaker breaker;
    private final Bulkhead bulkhead;

    public ResilientCall(ResiliencePolicy policy) {
        this.breaker = policy.circuitBreaker();
        this.bulkhead = policy.bulkhead();
    }

    public <T> T call(Supplier<T> remote) {
        try {
            return Bulkhead.decorateSupplier(bulkhead, CircuitBreaker.decorateSupplier(breaker, remote)).get();
        } catch (CallNotPermittedException e) {
            throw new DependencyFailure("Circuit open for " + breaker.getName());
        } catch (BulkheadFullException e) {
            throw new DependencyFailure("Too many concurrent calls to " + bulkhead.getName());
        }
    }

    public CircuitBreaker.State state() {
        return breaker.getState();
    }

    /** Forgets every recorded call, as after a startup warm-up whose failures should not count. */
    public void reset() {
        breaker.reset();
    }
}
