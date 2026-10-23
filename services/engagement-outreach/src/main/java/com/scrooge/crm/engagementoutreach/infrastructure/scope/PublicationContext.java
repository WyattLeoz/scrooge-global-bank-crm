package com.scrooge.crm.engagementoutreach.infrastructure.scope;

import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/** Only the local publisher can evaluate an unpublished candidate; no HTTP/config bypass exists. */
@Component
public class PublicationContext {
    public static final long GENERATION_LOCK = 0x534e415047454e4cL;
    private final ThreadLocal<Boolean> candidate = new ThreadLocal<>();
    public boolean candidate() { return Boolean.TRUE.equals(candidate.get()); }
    public <T> T evaluate(Supplier<T> work) {
        if (candidate()) throw new IllegalStateException("Nested candidate publication");
        candidate.set(true);
        try { return work.get(); } finally { candidate.remove(); }
    }
}
