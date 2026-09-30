package com.scrooge.crm.meetingcopilot.api;

import java.util.UUID;
import org.springframework.security.core.Authentication;

/**
 * The authenticated Agent making this request. {@link #from} centralizes the
 * one parse from {@link Authentication#getName()} to a {@link UUID}, so a
 * malformed principal name fails the same way everywhere rather than once
 * per controller.
 */
public record CallingAgent(UUID agentId) {

    public static CallingAgent from(Authentication authentication) {
        return new CallingAgent(UUID.fromString(authentication.getName()));
    }
}
