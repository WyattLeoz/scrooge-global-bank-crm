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
 */
public interface ExternalContextPort {

    List<ContextCandidate> gather(UUID clientId, Instant meetingStart);
}
