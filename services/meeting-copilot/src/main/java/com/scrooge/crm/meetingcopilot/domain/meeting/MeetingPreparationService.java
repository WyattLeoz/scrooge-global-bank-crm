package com.scrooge.crm.meetingcopilot.domain.meeting;

import com.scrooge.crm.meetingcopilot.domain.access.AgentClientAccessService;
import com.scrooge.crm.meetingcopilot.domain.context.ClientContact;
import com.scrooge.crm.meetingcopilot.domain.context.ClientDirectoryPort;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Opens a prep workspace: a meeting-shaped container for chatting about one
 * client when no meeting is scheduled yet. Invariant 1 comes first - nothing
 * is looked up or stored for a client the Agent is not assigned.
 *
 * <p>Starting prep twice for the same client returns the workspace that
 * already exists rather than a second one.
 *
 * <p>ponytail: two truly simultaneous first requests race on
 * {@code uq_meeting_prep_workspace}; the loser gets one 500 and its retry
 * returns the existing workspace. Catch the violation and re-read if that
 * ever shows up in practice.
 */
@Service
public class MeetingPreparationService {

    private static final String TITLE_PREFIX = "Meeting prep - ";
    private static final String UNNAMED_TITLE = "Meeting prep";

    private final Clock clock;
    private final MeetingRepository meetings;
    private final AgentClientAccessService accessControl;
    private final ClientDirectoryPort clientDirectory;

    public MeetingPreparationService(
            Clock clock, MeetingRepository meetings, AgentClientAccessService accessControl, ClientDirectoryPort clientDirectory) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.meetings = Objects.requireNonNull(meetings, "meetings");
        this.accessControl = Objects.requireNonNull(accessControl, "accessControl");
        this.clientDirectory = Objects.requireNonNull(clientDirectory, "clientDirectory");
    }

    /**
     * @throws com.scrooge.crm.meetingcopilot.domain.access.AccessDeniedException if the agent is not assigned this client
     * @throws com.scrooge.crm.meetingcopilot.domain.access.CrmUnavailableException if assignment could not be verified
     */
    public PrepWorkspace start(UUID agentId, UUID clientId) {
        accessControl.authorize(agentId, clientId);

        Optional<Meeting> existing = meetings.findByAgentIdAndClientIdAndPrepOnlyTrue(agentId, clientId);
        if (existing.isPresent()) {
            return new PrepWorkspace(existing.get(), false);
        }

        String title = clientDirectory.contact(clientId)
                .map(ClientContact::displayName)
                .filter(name -> !name.isBlank())
                .map(name -> TITLE_PREFIX + name)
                .orElse(UNNAMED_TITLE);
        Meeting created = meetings.save(Meeting.openPrep(UUID.randomUUID(), agentId, clientId, title, clock.instant()));
        return new PrepWorkspace(created, true);
    }

    /** The workspace, and whether this call created it (as opposed to finding the existing one). */
    public record PrepWorkspace(Meeting meeting, boolean created) {
    }
}
