package com.scrooge.crm.clientrequest.api.dto;

/** Where to send the browser to grant Gmail access. */
public record ConnectResponse(String authorizationUrl) {
}
