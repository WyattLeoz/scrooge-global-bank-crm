package com.scrooge.crm.meetingcopilot.api.dto;

import java.util.List;

/**
 * Never a bare array. MVP scope: one agent's few upcoming meetings, so this
 * wraps the full result rather than adding real {@code Pageable} support to
 * {@code MeetingRepository} - add when meeting volume calls for it.
 */
public record MeetingPage(List<MeetingResponse> items) {
}
