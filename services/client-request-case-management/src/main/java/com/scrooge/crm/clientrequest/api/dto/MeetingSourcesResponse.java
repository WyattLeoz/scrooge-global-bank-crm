package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.meetings.MeetingSourceService;
import java.time.Instant;

/** Where the signed-in agent's meetings can come from, and whether each source is ready. */
public record MeetingSourcesResponse(Calendar calendar, Fireflies fireflies, boolean builtIn) {

    public record Calendar(MeetingSourceService.CalendarState state) {
    }

    public record Fireflies(MeetingSourceService.FirefliesState state, String accountEmail, Instant connectedAt) {
    }

    public static MeetingSourcesResponse from(MeetingSourceService.Sources sources) {
        return new MeetingSourcesResponse(new Calendar(sources.calendar()), from(sources.fireflies()), sources.builtIn());
    }

    public static Fireflies from(MeetingSourceService.Fireflies fireflies) {
        return new Fireflies(fireflies.state(), fireflies.accountEmail(), fireflies.connectedAt());
    }
}