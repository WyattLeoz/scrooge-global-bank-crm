package com.scrooge.crm.meetingcopilot.api;

import com.scrooge.crm.meetingcopilot.api.dto.ConnectorStatusResponse;
import com.scrooge.crm.meetingcopilot.domain.external.ConnectorAvailabilityPort;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Whether the live Gmail/Calendar connectors are configured - backs the
 * Connectors settings screen (image 4). No connect/disconnect action lives
 * here: turning a connector on requires an OAuth refresh token minted
 * out-of-band into {@code .env}, per each property record's Javadoc, so this
 * endpoint only reports what is already true rather than pretending to start
 * a flow it cannot complete.
 */
@RestController
@RequestMapping(path = "/api/v1/connectors", produces = MediaType.APPLICATION_JSON_VALUE)
public class ConnectorStatusController {

    private final ConnectorAvailabilityPort availability;

    public ConnectorStatusController(ConnectorAvailabilityPort availability) {
        this.availability = availability;
    }

    @GetMapping
    public ConnectorStatusResponse get() {
        return new ConnectorStatusResponse(availability.gmailEnabled(), availability.calendarEnabled());
    }
}
