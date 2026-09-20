package com.scrooge.crm.meetingcopilot.domain.generation;

import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.traceability.SourceReference;
import com.scrooge.crm.meetingcopilot.domain.traceability.SourceReferenceRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Orchestrates invariants 2 and 3: generates draft documents for a meeting
 * pack and records a {@link SourceReference} for every contributing item, so
 * generation always leaves an auditable trail. Every document this writes is
 * {@link DocumentStatus#READY_FOR_REVIEW} - approval is Phase 6's, through an
 * explicit Agent action only.
 */
@Service
public class MeetingPackService {

    private final Clock clock;
    private final DocumentGenerationPort generator;
    private final GeneratedDocumentRepository documents;
    private final SourceReferenceRepository sourceReferences;

    public MeetingPackService(
            Clock clock, DocumentGenerationPort generator,
            GeneratedDocumentRepository documents, SourceReferenceRepository sourceReferences) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.generator = Objects.requireNonNull(generator, "generator");
        this.documents = Objects.requireNonNull(documents, "documents");
        this.sourceReferences = Objects.requireNonNull(sourceReferences, "sourceReferences");
    }

    /**
     * Generates the Smart Meeting Pack's core documents - a brief and
     * talking points - from {@code items}, sharing one pack ID.
     *
     * @throws IllegalArgumentException if {@code grant} was not issued for this meeting's client
     */
    @Transactional
    public List<GeneratedDocument> generatePack(ClientAccessGrant grant, Meeting meeting, List<ContextItem> items) {
        requireGrantMatches(grant, meeting);
        UUID packId = UUID.randomUUID();
        GeneratedDocument brief = generateOne(meeting, packId, DocumentKind.MEETING_BRIEF, items, "");
        GeneratedDocument talkingPoints = generateOne(meeting, packId, DocumentKind.TALKING_POINTS, items, "");
        return List.of(brief, talkingPoints);
    }

    /**
     * Generates one follow-up email draft from the agent's own post-meeting
     * {@code notes} - free text the agent wrote, not a retrieved record, so
     * it produces no {@link SourceReference} (there is nothing to trace it
     * back to).
     *
     * @throws IllegalArgumentException if {@code grant} was not issued for this meeting's client
     */
    @Transactional
    public GeneratedDocument generateFollowUp(ClientAccessGrant grant, Meeting meeting, String notes) {
        requireGrantMatches(grant, meeting);
        return generateOne(meeting, UUID.randomUUID(), DocumentKind.FOLLOW_UP_EMAIL, List.of(), notes);
    }

    private GeneratedDocument generateOne(Meeting meeting, UUID packId, DocumentKind kind, List<ContextItem> sources, String notes) {
        Instant now = clock.instant();
        String body = generator.generate(new GenerationRequest(kind, meeting.title(), meeting.scheduledStart(), sources, notes));

        GeneratedDocument document = documents.save(GeneratedDocument.generate(
                UUID.randomUUID(), meeting.id(), packId, kind, DocumentStatus.READY_FOR_REVIEW, body, now));

        List<SourceReference> references = sources.stream()
                .map(item -> SourceReference.trace(
                        UUID.randomUUID(), document.id(), item.id(), item.sourceKind(),
                        item.sourceRef(), item.occurredAt(), now))
                .toList();
        sourceReferences.saveAll(references);

        return document;
    }

    /** Every document generated for a meeting, across every pack - backs the meeting detail/readiness read. */
    public List<GeneratedDocument> documentsOf(UUID meetingId) {
        return documents.findByMeetingId(meetingId);
    }

    /** Every document in one generation run. */
    public List<GeneratedDocument> documentsOfPack(UUID packId) {
        return documents.findByPackId(packId);
    }

    private static void requireGrantMatches(ClientAccessGrant grant, Meeting meeting) {
        Objects.requireNonNull(grant, "grant");
        Objects.requireNonNull(meeting, "meeting");
        if (!grant.clientId().equals(meeting.clientId())) {
            throw new IllegalArgumentException("grant is not for this meeting's client");
        }
    }
}
