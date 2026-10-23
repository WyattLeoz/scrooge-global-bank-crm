package com.scrooge.crm.engagementoutreach.domain.engagement;

/**
 * The outcome of refreshing one client's engagement.
 *
 * @param previous the cached state before; {@code null} if the client had none
 * @param transition the transition written; {@code null} if the state did not change
 */
public record EngagementChange(EngagementResult result, EngagementState previous, EngagementTransition transition) {

    public boolean changed() {
        return transition != null;
    }
}
