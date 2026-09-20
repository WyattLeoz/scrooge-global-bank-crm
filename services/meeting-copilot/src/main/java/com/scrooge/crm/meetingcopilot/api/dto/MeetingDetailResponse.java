package com.scrooge.crm.meetingcopilot.api.dto;

import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocument;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingOrigin;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** One meeting plus its documents' readiness - serves GET /meetings/{meetingId}. */
public record MeetingDetailResponse(
        UUID id, String title, Instant scheduledStart, Instant scheduledEnd,
        MeetingOrigin origin, List<DocumentReadinessResponse> readiness) {

    public static MeetingDetailResponse from(Meeting meeting, List<GeneratedDocument> documents) {
        return new MeetingDetailResponse(
                meeting.id(), meeting.title(), meeting.scheduledStart(), meeting.scheduledEnd(), meeting.origin(),
                documents.stream().map(DocumentReadinessResponse::from).toList());
    }
}
