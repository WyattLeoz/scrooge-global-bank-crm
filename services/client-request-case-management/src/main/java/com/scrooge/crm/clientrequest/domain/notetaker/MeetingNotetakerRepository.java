package com.scrooge.crm.clientrequest.domain.notetaker;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface MeetingNotetakerRepository extends JpaRepository<MeetingNotetaker, UUID> {

    Optional<MeetingNotetaker> findByIdAndAgentId(UUID id, String agentId);

    Optional<MeetingNotetaker> findByAgentIdAndEventId(String agentId, String eventId);

    List<MeetingNotetaker> findByAgentIdAndEventIdIn(String agentId, Collection<String> eventIds);

    /** Every agent's bots with this client whose transcripts are not yet deleted. */
    List<MeetingNotetaker> findByClientIdAndPurgedAtIsNull(String clientId);

    List<MeetingNotetaker> findByAgentIdAndClientIdAndStatusAndPurgedAtIsNullOrderBySentAtDesc(String agentId, String clientId,
        MeetingNotetaker.Status status);

    /** The agent's bots still joining or in a call, sent since {@code since}, latest first. */
    List<MeetingNotetaker> findByAgentIdAndStatusInAndSentAtAfterOrderBySentAtDesc(String agentId,
        Collection<MeetingNotetaker.Status> statuses, Instant since, Limit limit);

    /**
     * Transcripts to delete: the agent took the bot out, a deletion was asked for and not yet confirmed, or its meeting
     * ended (or it was sent) before {@code cutoff}.
     */
    @Query("""
        select n from MeetingNotetaker n
        where n.purgedAt is null
          and (n.status = com.scrooge.crm.clientrequest.domain.notetaker.MeetingNotetaker.Status.STOPPED
               or n.deleteRequestedAt is not null
               or coalesce(n.endedAt, n.sentAt) < :cutoff)
        order by n.sentAt""")
    List<MeetingNotetaker> findToPurge(Instant cutoff, Limit limit);
}
