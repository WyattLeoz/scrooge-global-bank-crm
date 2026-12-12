package com.scrooge.crm.meetingcopilot.api.dto;

import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocument;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingOrigin;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** One meeting plus its documents' readiness, newest document first - serves GET /meetings/{meetingId}. */
public record MeetingDetailResponse(
        UUID id, String title, Instant scheduledStart, Instant scheduledEnd,
        MeetingOrigin origin, UUID clientId, boolean prepOnly, List<DocumentReadinessResponse> readiness) {

    public static MeetingDetailResponse from(Meeting meeting, List<GeneratedDocument> documents, Map<UUID, String> chatTitles) {
        return new MeetingDetailResponse(
                meeting.id(), meeting.title(), meeting.scheduledStart(), meeting.scheduledEnd(), meeting.origin(),
                meeting.clientId(), meeting.isPrepOnly(),
                documents.stream()
                        .sorted(Comparator.comparing(GeneratedDocument::createdAt).reversed())
                        .map(document -> DocumentReadinessResponse.from(document, chatTitles))
                        .toList());
    }
}
