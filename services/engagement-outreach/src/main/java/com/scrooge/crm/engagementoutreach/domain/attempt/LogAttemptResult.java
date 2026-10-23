package com.scrooge.crm.engagementoutreach.domain.attempt;

import com.scrooge.crm.engagementoutreach.domain.client.ClosureReason;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementState;
import com.scrooge.crm.engagementoutreach.domain.history.AttemptView;
import com.scrooge.crm.engagementoutreach.domain.membership.MembershipChange;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * What logging an attempt did (spec §9 step 10). Stored as JSON with the attempt, so a retry
 * with the same Idempotency-Key gets exactly this back.
 *
 * @param summary one line for the toast, e.g. "Rajesh Kumar moved Dormant → Unreachable and
 *     was removed from all queues"
 */
public record LogAttemptResult(UUID clientId, AttemptView attempt, Effects effects, String summary) {

    /**
     * @param stateChange null if the engagement state did not change
     * @param callback the callback this attempt created, if any
     * @param resolvedCallbackId the open callback this attempt completed or replaced, if any
     * @param closure the closure this attempt created (DO_NOT_CONTACT), if any
     * @param cooldownUntil set when this attempt started a NOT_INTERESTED cooldown
     * @param warnings things worth showing, e.g. limits skipped for a late log
     */
    public record Effects(StateChange stateChange, Callback callback, UUID resolvedCallbackId, Closure closure,
            Instant cooldownUntil, List<MembershipChange> membershipChanges, List<String> warnings) {

        public Effects {
            membershipChanges = List.copyOf(membershipChanges);
            warnings = List.copyOf(warnings);
        }
    }

    public record StateChange(EngagementState from, EngagementState to, String reasonCode, String reasonText) {
    }

    public record Callback(UUID callbackId, Instant dueAt) {
    }

    public record Closure(UUID closureId, ClosureReason reason) {
    }
}
