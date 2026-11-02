package com.scrooge.crm.engagementoutreach.domain.attempt;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.scrooge.crm.engagementoutreach.domain.client.ClosureReason;
import com.scrooge.crm.engagementoutreach.domain.history.AttemptView;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * What logging an attempt did. Stored as JSON with the attempt, so a retry with the same
 * Idempotency-Key gets exactly this back. Responses stored by earlier releases also carry an
 * engagement state change and campaign membership changes; a replay ignores them.
 *
 * @param summary one line for the toast, e.g. "Recorded a phone call: connected."
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record LogAttemptResult(UUID clientId, AttemptView attempt, Effects effects, String summary) {

    /**
     * @param callback the callback this attempt booked, if any
     * @param resolvedCallbackId the open callback this attempt completed or replaced, if any
     * @param closure the closure this attempt created (DO_NOT_CONTACT), if any
     * @param cooldownUntil set when this attempt started a NOT_INTERESTED cooldown
     * @param warnings things worth showing, e.g. limits skipped for a late log
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Effects(Callback callback, UUID resolvedCallbackId, Closure closure, Instant cooldownUntil,
            List<String> warnings) {

        public Effects {
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Callback(UUID callbackId, Instant dueAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Closure(UUID closureId, ClosureReason reason) {
    }
}
