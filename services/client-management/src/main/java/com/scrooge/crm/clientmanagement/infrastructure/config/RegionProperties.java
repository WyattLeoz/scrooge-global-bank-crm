package com.scrooge.crm.clientmanagement.infrastructure.config;

import java.time.ZoneId;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("crm.region")
public record RegionProperties(String country, String state, ZoneId calendarZone) {

    public RegionProperties {
        if (country == null || country.isBlank()) {
            throw new IllegalArgumentException("crm.region.country is required");
        }
        if (state == null || state.isBlank()) {
            throw new IllegalArgumentException("crm.region.state is required");
        }
        if (calendarZone == null) {
            throw new IllegalArgumentException("crm.region.calendar-zone is required");
        }
    }
}

