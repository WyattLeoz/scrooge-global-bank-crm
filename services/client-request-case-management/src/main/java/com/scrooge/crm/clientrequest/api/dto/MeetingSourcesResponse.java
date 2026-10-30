package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.meetings.MeetingSourceService;
import java.time.Instant;

/** Where the signed-in agent's meetings can come from, and whether each source is ready. */
public record MeetingSourcesResponse(Calendar calendar, Fireflies fireflies, boolean builtIn) {

    /** {@code viaGmail}: connected through an older Gmail grant, so there is no separate connection to remove. */
    public record Calendar(MeetingSourceService.CalendarState state, String accountEmail, Instant connectedAt,
                           Instant lastUsedAt, boolean viaGmail) {
    }

    public record Fireflies(MeetingSourceService.FirefliesState state, String accountEmail, Instant connectedAt, Instant lastUsedAt) {
    }

    public static MeetingSourcesResponse from(MeetingSourceService.Sources sources) {
        MeetingSourceService.Calendar calendar = sources.calendar();
        return new MeetingSourcesResponse(
            new Calendar(calendar.state(), calendar.accountEmail(), calendar.connectedAt(), calendar.lastUsedAt(), calendar.viaGmail()),
            from(sources.fireflies()), sources.builtIn());
    }

    public static Fireflies from(MeetingSourceService.Fireflies fireflies) {
        return new Fireflies(fireflies.state(), fireflies.accountEmail(), fireflies.connectedAt(), fireflies.lastUsedAt());
    }
}
