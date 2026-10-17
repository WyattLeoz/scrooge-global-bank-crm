package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.mailbox.MailboxConnectionService;
import java.time.Instant;

public record MailboxStatusResponse(MailboxConnectionService.State state, String emailAddress, Instant connectedAt, Instant lastFetchedAt) {

    public static MailboxStatusResponse from(MailboxConnectionService.Status status) {
        return new MailboxStatusResponse(status.state(), status.emailAddress(), status.connectedAt(), status.lastFetchedAt());
    }
}
