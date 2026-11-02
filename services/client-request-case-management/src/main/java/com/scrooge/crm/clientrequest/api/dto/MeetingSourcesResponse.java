package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.meetings.MeetingSourceService;
import java.time.Instant;

/** Where the signed-in agent's meetings can come from, and whether the source is ready. */
public record MeetingSourcesResponse(Calendar calendar, boolean builtIn) {

    /** {@code viaGmail}: connected through an older Gmail grant, so there is no separate connection to remove. */
    public record Calendar(MeetingSourceService.CalendarState state, String accountEmail, Instant connectedAt,
                           Instant lastUsedAt, boolean viaGmail) {
    }

    public static MeetingSourcesResponse from(MeetingSourceService.Sources sources) {
        MeetingSourceService.Calendar calendar = sources.calendar();
        return new MeetingSourcesResponse(
            new Calendar(calendar.state(), calendar.accountEmail(), calendar.connectedAt(), calendar.lastUsedAt(), calendar.viaGmail()),
            sources.builtIn());
    }
}
