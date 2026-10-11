package com.scrooge.crm.meetingcopilot.domain.external;

import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Approved external context reached through an MCP connector or adapter -
 * Gmail and Google Calendar (source spec Component 2). {@code meetingStart}
 * is the instant the adapter's window is measured from (see
 * {@code ContextAssemblyService}): the meeting's start, or "now" for a prep
 * workspace. It lets a real adapter scope its query rather than fetching a
 * connector's entire history.
 *
 * <p>{@link #toolName()} is how the agentic chat loop asks for this source by
 * name (invariant 4 applies per call, not just once up front - see
 * {@code ChatService}).
 *
 * <p><b>Per-Agent credentials.</b> A connector reads the mailbox, calendar or
 * recordings of the Agent who is asking, with that Agent's own connection -
 * {@code agentId} is how an adapter finds it, and there is deliberately no way
 * to name anyone else's.
 *
 * <p>Invariant 3: even one Agent's account holds more than one client's
 * traffic, so a connector must narrow every query to the client.
 * {@code clientEmail} - the address the CRM has registered for this client - is
 * the only identity it may filter on; a connector that cannot filter by it
 * must return nothing rather than the account's whole window.
 */
public interface ExternalContextPort {

    /**
     * @throws com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException if this Agent's connection
     *         cannot be used (needs reconnecting, a permission is missing) or the provider fails - so an unreadable
     *         source is reported as unavailable, never as "no records"
     */
    List<ContextCandidate> gather(UUID agentId, UUID clientId, String clientEmail, Instant meetingStart);

    String toolName();

    /**
     * Whether this Agent has connected this source. Only connected sources are
     * offered to the model as tools, so it is never invited to call one that
     * would silently return nothing.
     */
    boolean isAvailable(UUID agentId);
}
