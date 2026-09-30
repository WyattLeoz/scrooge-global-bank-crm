package com.scrooge.crm.meetingcopilot.domain.external;

import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Approved external context reached through an MCP connector or adapter -
 * Gmail, Google Calendar, Zoom (source spec Component 2). {@code meetingStart}
 * lets a real adapter scope its query around the meeting rather than fetching
 * a connector's entire history.
 *
 * <p>{@link #toolName()} is how the agentic chat loop asks for this source by
 * name (invariant 4 applies per call, not just once up front - see
 * {@code ChatService}). A live adapter and its stub share a tool name on
 * purpose: whichever is currently wired answers the same request, exactly
 * like today's mutual-exclusion-via-conditional-bean pattern for Gmail.
 */
public interface ExternalContextPort {

    List<ContextCandidate> gather(UUID clientId, Instant meetingStart);

    String toolName();
}
